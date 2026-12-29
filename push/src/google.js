import { createRemoteJWKSet, importPKCS8, jwtVerify, SignJWT } from 'jose';

const keys = createRemoteJWKSet(new URL(
  'https://www.googleapis.com/service_accounts/v1/jwk/securetoken@system.gserviceaccount.com',
), { timeoutDuration: 5000, cooldownDuration: 30000 });

export async function identity(token, env) {
  const { payload } = await jwtVerify(token, keys, {
    algorithms: ['RS256'], audience: env.FIREBASE_PROJECT_ID,
    issuer: `https://securetoken.google.com/${env.FIREBASE_PROJECT_ID}`,
    clockTolerance: 10, requiredClaims: ['sub', 'iat', 'exp', 'auth_time'],
  });
  if (!payload.sub || payload.sub.length > 128 || /[.#$\[\]/]/.test(payload.sub)) throw new Error('identity');
  return payload.sub;
}

export async function readRoom(env, room, path, token) {
  const url = new URL(`${env.FIREBASE_DATABASE_URL}/rooms/${room}/${path}.json`);
  url.searchParams.set('auth', token);
  const response = await fetch(url, { redirect: 'error', cache: 'no-store', signal: AbortSignal.timeout(7000) });
  if (response.status === 401 || response.status === 403) return undefined;
  if (!response.ok) throw Object.assign(new Error('database'), { code: `database_http_${response.status}` });
  return response.json();
}

let oauth;
let pending;
async function accessToken(env) {
  if (oauth && oauth.expires > Date.now() + 60000) return oauth.token;
  if (pending) return pending;
  pending = (async () => {
    const account = JSON.parse(env.FCM_SERVICE_ACCOUNT_JSON);
    if (account.project_id !== env.FIREBASE_PROJECT_ID || account.type !== 'service_account') throw new Error('config');
    const key = await importPKCS8(account.private_key, 'RS256');
    const assertion = await new SignJWT({ scope: 'https://www.googleapis.com/auth/firebase.messaging' })
      .setProtectedHeader({ alg: 'RS256' }).setIssuer(account.client_email)
      .setAudience('https://oauth2.googleapis.com/token').setIssuedAt().setExpirationTime('1h').sign(key);
    const response = await fetch('https://oauth2.googleapis.com/token', {
      method: 'POST', redirect: 'error', signal: AbortSignal.timeout(7000),
      body: new URLSearchParams({ grant_type: 'urn:ietf:params:oauth:grant-type:jwt-bearer', assertion }),
    });
    if (!response.ok) throw new Error('oauth');
    const result = await response.json();
    if (typeof result.access_token !== 'string') throw new Error('oauth');
    oauth = { token: result.access_token, expires: Date.now() + Math.min(result.expires_in || 3600, 3600) * 1000 };
    return oauth.token;
  })();
  try { return await pending; } finally { pending = undefined; }
}

/** Never return Google bodies or identifiers to clients or logs. */
export async function sendFcm(env, token, data) {
  try {
    const bearer = await accessToken(env);
    const response = await fetch(`https://fcm.googleapis.com/v1/projects/${env.FIREBASE_PROJECT_ID}/messages:send`, {
      method: 'POST', redirect: 'error', signal: AbortSignal.timeout(7000),
      headers: { Authorization: `Bearer ${bearer}`, 'Content-Type': 'application/json' },
      body: JSON.stringify({ message: {
        token, data,
        // Data-only: the app applies preferences and one dedup ledger to both
        // realtime and push messages. Never let the SDK auto-post a second copy.
        android: { priority: 'HIGH', ttl: data.kind === 'invite' ? '3600s' : '86400s' },
      } }),
    });
    if (response.ok) return 'sent';
    if (response.status === 401) { oauth = undefined; return 'retry'; }
    if (response.status === 403 || response.status === 429 || response.status >= 500) return 'retry';
    const result = await response.json().catch(() => ({}));
    if (result.error?.details?.some(item => item.errorCode === 'UNREGISTERED')) return 'unregistered';
    return 'rejected';
  } catch { return 'retry'; }
}
