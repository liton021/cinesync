#!/bin/sh
# Runs the phone instrumentation suite inside the emulator started by build.yml.
# The emulator occasionally kills the instrumentation process before any test
# reports a failure; retry that case once, but never retry assertion failures.

run_tests() {
  adb shell am instrument -w -r -e firebaseSmoke "${CINESYNC_FIREBASE_SMOKE:-false}" com.liton.cinesync.debug.test/androidx.test.runner.AndroidJUnitRunner | tee phone-results.txt
  grep -Eq '^OK \([1-9][0-9]* tests?\)' phone-results.txt
}

if ! run_tests; then
  if grep -q 'Process crashed' phone-results.txt; then
    cp phone-results.txt phone-results-attempt1.txt
    adb logcat -d -b crash -t 200 > phone-crash-attempt1.txt || true
    echo '::warning::Instrumentation process crashed; retrying once'
    adb shell am force-stop com.liton.cinesync.debug
    sleep 2
    run_tests || true
  fi
fi

adb logcat -d -b crash -t 200 > phone-crash.txt || true
adb logcat -d -s chromium AndroidRuntime TestRunner > phone-player.txt || true
adb logcat -d -s CineSyncRelaySmoke CinesyncRelay FirebaseDatabase FirebaseAuth > phone-relay.txt || true
adb pull /sdcard/Android/data/com.liton.cinesync.debug/files/screenshots || (timeout 60s adb wait-for-device && adb pull /sdcard/Android/data/com.liton.cinesync.debug/files/screenshots) || echo '::warning::Screenshot transfer failed'

grep -Eq '^OK \([1-9][0-9]* tests?\)' phone-results.txt
