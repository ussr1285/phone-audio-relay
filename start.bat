@echo off
chcp 65001 >nul
rem PC 소리를 USB로 휴대폰 Chrome에 보낸다. 휴대폰에서 화면을 한 번 누르면 재생된다.
cd /d %~dp0
adb reverse tcp:8777 tcp:8777
adb shell am start -a android.intent.action.VIEW -d http://127.0.0.1:8777/ -p com.android.chrome
netstat -ano | findstr /R /C:"127.0.0.1:8777 .*LISTENING" >nul
if %errorlevel%==0 (
  echo 서버가 이미 켜져 있어요. 휴대폰 페이지만 다시 열었어요.
  timeout /t 3 >nul
  exit /b
)
echo 이 창을 닫으면 소리 전송이 멈춰요.
.venv\Scripts\python -u relay.py
