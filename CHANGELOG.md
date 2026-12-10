# Changelog

The newest section is used as the release notes on GitHub.

## Reliability update

- **An alarm always gets through.** Android sometimes refuses to start ringing from the background (for
  example right after the app is reopened following a force-stop). The app now retries a couple of
  seconds later with an exact alarm-clock wake-up, which Android always allows, until the alarm rings.
  This covers normal alarms, alarms resumed after a reboot, and still-awake re-rings.
- **Still-awake check:** if the phone restarts during a check while another alarm is ringing, the check
  now stays on screen so you can still answer it.
- Stress-tested: 100,000 simulated mornings of random alarms, answers, reboots and clashing alarms,
  checking after every step that a running check always has its wake-up set, always shows its prompt
  when asking, and always rings when missed.

## Bulletproof "Are you still awake?" check

The check that makes sure you didn't fall back asleep can no longer be dodged:

- **No more one-tap "I'm up".** The check opens full-screen over the lock screen and you prove you're
  awake with a real task: type a code on a keypad that's shuffled every time, hold a button for 3 seconds,
  or solve a mate in one. Pick one in Settings and try it with **Try a practice check**.
- **Rebooting or force-stopping doesn't escape it.** The check is saved and picked up again as soon as the
  phone or app is back. If you switch the phone off while being asked, the alarm rings when it's back on.
- **Exact timing**, even in battery-saving deep sleep (Doze).
- **A missed check never counts as passed.** Skipping the re-ring just leads to another check. Choose how
  many checks you must pass, and after how many misses it gives up.
- **Settings are locked in while a check runs.** Changing or switching off the check only affects the
  next one; cancelling a running check needs a solved puzzle.
- **No clashes:** if another alarm is ringing when a check is due, the check waits for it.
- Opening the app during a check takes you straight to it.

## Earlier

- Fix: the app didn't open on some phones, and built-in alarm tunes were missing. Crashes now show a
  report you can copy.
- Fully configurable still-awake check: vibration first, then a gentle fade into full blast.
- First release.
