# Real-Device Verification Checklist (Android 12–15)

Run every check below on a real physical Android phone before relying on the app daily:

## 1. Build & Install
- [ ] `./gradlew testDebugUnitTest` passes with 0 failures (`DoseEngineTest`, `AlarmAndAgeTest`, `JalaliAndFoodTest`, `MigrationAndSecurityTest`).
- [ ] `./gradlew assembleDebug` succeeds cleanly with Room schema exported under `app/schemas/`.
- [ ] `./gradlew assembleRelease` succeeds with R8 minification enabled and zero serialization/Room runtime crashes.
- [ ] Install-over upgrade preserves all entries, settings, custom foods, PIN, and scheduled alarms.

## 2. Migration from v1.8.20
- [ ] Export JSON backup from the previous v1.8.20 app.
- [ ] Import via **تنظیمات → بازیابی / مهاجرت**.
- [ ] Import the **same** file a second time and verify `0 جدید` and all entries reported as duplicates skipped.
- [ ] Verify child settings, meal history, and Jalali dates match identically.

## 3. Persian RTL, Jalali & Accessibility
- [ ] Entire app renders RTL with zero clipped headers or overlapping bottom navigation labels at 360dp width.
- [ ] Increase system font scale to 130% and verify cards, inputs, and buttons remain usable.
- [ ] Open the Jalali date/time picker in both light and dark (night) mode; confirm high contrast and no Gregorian dates visible.
- [ ] Test TalkBack focus order and touch-target sizes (≥48dp) on Home, Glucose, Food, and Emergency Hypo screens.
- [ ] Test Persian digits and `٫` decimal input on Gboard/Samsung keyboard.

## 4. Critical Safety & Medical Behavior
- [ ] Fresh install shows no fake doctor regimen and does not auto-confirm `doctorConfirmed`.
- [ ] Hypo (< threshold) blocks dose calculation, shows ISPAD weight-based treatment grams, and starts 15-minute retest alarm.
- [ ] Recording a recovery reading (>= threshold) inside the same hypo event cancels the retest alarm immediately (R2).
- [ ] Stale glucose at 30:15 blocks dose calculation for carb meals; 30:00 is accepted.
- [ ] Unknown-carb item never silently computes 0; triggers «از … بپرس» warning.
- [ ] Combined zero-unit foods (>7 g real carbs) add overflow units.
- [ ] Companion `use` phone can confirm pending meals («زدم»/«نزدم») but cannot edit settings or injected doses (R1/R4).

## 5. Native Android Capabilities
- [ ] Exact alarm permission prompt and battery optimization exception work.
- [ ] Alarms fire with screen locked and app closed (two-hour check, late fat/protein, basal, hypo retest).
- [ ] Reboot phone and confirm `BootReceiver` restores upcoming alarms.
- [ ] Full-screen alarm opens `CriticalAlarmActivity` only for urgent hypo/doctor-enabled night alarms.
- [ ] Launcher app shortcuts (**ثبت قند**، **غذا و انسولین**، **افت قند**) open directly to the right screen.
- [ ] Home-screen widget displays last glucose and next alarm time in Persian.
- [ ] PDF doctor report, CSV export, and JSON backup share cleanly via Android Share Sheet and SAF.
- [ ] Manager PIN lockout triggers after 5 wrong attempts.
