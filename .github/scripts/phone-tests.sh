#!/bin/sh
# Runs the phone instrumentation suite inside the emulator started by build.yml.
# The emulator occasionally kills the instrumentation process before any test
# reports a failure; retry that case once, but never retry assertion failures.

# The cold-boot unlock key may time out before Pixel Launcher has focus.
# WindowManager records this before the ANR dialog appears (sometimes after
# instrumentation starts). Only recover the launcher, before running any test.
if adb logcat -d -b main -b system -s WindowManager:I ActivityManager:E | grep -q 'ANR in .*com.google.android.apps.nexuslauncher'; then
  echo '::warning::Restarting unresponsive emulator launcher before testing'
  adb shell am force-stop com.google.android.apps.nexuslauncher
  adb shell am start -W -a android.intent.action.MAIN -c android.intent.category.HOME || exit 1
fi

adb logcat -v threadtime > phone-logcat.txt &
phone_logcat_pid=$!
trap 'kill "$phone_logcat_pid" 2>/dev/null || true' EXIT

run_tests() {
  timeout 300s adb shell am instrument -w -r -e firebaseSmoke false -e pushSmoke false -e notClass com.liton.cinesync.ui.RoomLifecycleTest com.liton.cinesync.debug.test/androidx.test.runner.AndroidJUnitRunner | tee phone-results.txt
  grep -Eq '^OK \([1-9][0-9]* tests?\)' phone-results.txt
}

run_lifecycle() {
  # Start a fresh app/instrumentation process for real Activity and SystemUI
  # transitions, independent of the component-only Compose test activities.
  timeout 210s adb shell am instrument -w -r -e class com.liton.cinesync.ui.RoomLifecycleTest com.liton.cinesync.debug.test/androidx.test.runner.AndroidJUnitRunner | tee phone-lifecycle-results.txt
  grep -Eq '^OK \(1 test\)' phone-lifecycle-results.txt
}

run_firebase() {
  timeout 90s adb shell am instrument -w -r -e firebaseSmoke true -e class com.liton.cinesync.sync.signaling.FirebaseRoomSmokeTest com.liton.cinesync.debug.test/androidx.test.runner.AndroidJUnitRunner | tee phone-firebase-results.txt
  grep -Eq '^OK \(1 test\)' phone-firebase-results.txt
}

run_push() {
  timeout 240s adb shell am instrument -w -r -e pushSmoke true -e class com.liton.cinesync.push.PushDeliverySmokeTest com.liton.cinesync.debug.test/androidx.test.runner.AndroidJUnitRunner | tee phone-push-results.txt
  grep -Eq '^OK \(1 test\)' phone-push-results.txt
}

status=0
if ! run_tests; then
  if grep -q 'Process crashed' phone-results.txt; then
    cp phone-results.txt phone-results-attempt1.txt
    timeout 10s adb logcat -d -b crash -t 200 > phone-crash-attempt1.txt || true
    echo '::warning::Instrumentation process crashed; retrying once'
    timeout 10s adb shell am force-stop com.liton.cinesync.debug
    sleep 2
    run_tests || status=1
  else
    status=1
  fi
fi

if [ "${CINESYNC_PUSH_SMOKE:-false}" = "true" ]; then
  run_push || status=1
fi

run_lifecycle || status=1

if [ "${CINESYNC_FIREBASE_SMOKE:-false}" = "true" ]; then
  # Run after the UI suite: WebView startup is sensitive to a busy emulator.
  run_firebase || status=1
fi

if [ "${CINESYNC_PUSH_SMOKE:-false}" = "true" ]; then
  python3 .github/scripts/killed-push-check.py || status=1
fi

timeout 10s adb logcat -d -b crash -t 200 > phone-crash.txt || true
timeout 10s adb logcat -d -s chromium AndroidRuntime TestRunner > phone-player.txt || true
timeout 10s adb logcat -d -s CineSyncRelaySmoke CinesyncRelay FirebaseDatabase FirebaseAuth > phone-relay.txt || true
timeout 30s adb pull /sdcard/Android/data/com.liton.cinesync.debug/files/screenshots || echo '::warning::Screenshot transfer failed'

exit "$status"
