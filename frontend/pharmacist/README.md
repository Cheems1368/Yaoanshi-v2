# Pharmacist Web and Android

Independent pharmacist MVP client for Yaoshian.

## Scope

- Dashboard
- Patients
- Prescriptions
- Work orders
- Profile

## Commands

```bash
npm install
npm run dev
npm run build
```

## Local runtime

- Dev port: `3003`
- API prefix: `/admin-api/**`
- MVP API/WebSocket proxy target: `http://127.0.0.1:8080`; unmatched legacy APIs retain `http://localhost:48080`

## Android USB demo

The APK currently targets the approved Redmi K20 Pro / Android 11 demo. Keep USB debugging authorized and the isolated local stack running. From the repository root:

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File ops/local-ocr/start.ps1 -Validation
cd frontend/pharmacist
npm ci
npm run android:build
npm run android:demo
```

`JAVA21_HOME` must identify JDK 21; `ANDROID_HOME` must identify the installed SDK. The build script runs Web build, Capacitor sync, native unit tests and debug assembly. Output: `android/app/build/outputs/apk/debug/app-debug.apk`. The demo command installs the APK, forwards ports 3003/8080/9000, opens the app and watches USB reconnects. Use `-NoInstall` with the underlying PowerShell script when only restoring forwarding.

Sign in with the existing pharmacist account. Web and phone maintain independent sessions. The phone exposes three work-order queues and associated patient context; patient/plan maintenance remains on desktop. While signed in, the silent receiving-status notification must remain present. MIUI requires app 发声权限 and system 响铃时振动; public Android checks cannot fully detect those vendor settings. System volume, silent mode and Do Not Disturb are respected.

For the automated ten-minute lock-screen check, first unlock and log into the phone app, then set `ADB_PATH`, `E2E_PHARMACIST_USERNAME`, `E2E_PHARMACIST_PASSWORD`, `E2E_DOCTOR_USERNAME`, `E2E_DOCTOR_PASSWORD` in the process environment and run `npm run android:verify-notifications`. The script locks the phone and checks consultation/new-medication orders, patient followups and doctor decisions within five seconds, recording sanitized evidence under `tmp/pharmacist-android`. It does not record credentials or verify human hearing/touch. Shortening `E2E_LOCK_MINUTES` is useful for smoke checks but does not satisfy ten-minute acceptance.

The local demo needs the computer and USB connection. Public deployment, vendor push, force-stop/swipe-kill and reboot recovery are outside its current qualification. Stop owned local applications from the repository root with `powershell -NoProfile -ExecutionPolicy Bypass -File ops/local-ocr/stop.ps1`; this retains data and infrastructure.

## Structure

```text
src/
  app/
  modules/pharmacist/
  shared/
  views/
  router/
  layout/
```
