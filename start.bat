@echo off
chcp 65001 >nul
rem PC 소리를 USB로 휴대폰에 보낸다.
rem 휴대폰에 앱(io.phoneaudiorelay.app)이 있으면 앱을 켜고, 없으면 Chrome 페이지를 연다.
cd /d %~dp0
adb reverse tcp:8777 tcp:8777 >nul
adb reverse tcp:8778 tcp:8778 >nul
adb shell pm path io.phoneaudiorelay.app | findstr package: >nul
if %errorlevel%==0 (
  adb shell am start -n io.phoneaudiorelay.app/.MainActivity --ez autostart true >nul
  echo 휴대폰 앱을 켰어요.
) else (
  adb shell am start -a android.intent.action.VIEW -d http://127.0.0.1:8777/ -p com.android.chrome >nul
  echo 휴대폰 Chrome 페이지를 열었어요. 화면을 한 번 누르면 재생돼요.
)
netstat -ano | findstr /R /C:"127.0.0.1:8777 .*LISTENING" >nul
if %errorlevel%==0 (
  echo 서버가 이미 켜져 있어요.
  timeout /t 3 >nul
  exit /b
)
echo 이 창을 닫으면 소리 전송이 멈춰요.
.venv\Scripts\python -u relay.py
