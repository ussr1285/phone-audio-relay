# phone-audio-relay

소리 장치나 블루투스가 없는 Windows PC의 소리를 USB로 연결한 Android 휴대폰에 보내요.
휴대폰에 블루투스 헤드셋이 연결돼 있으면 그 헤드셋으로 나가요.
받는 쪽은 안드로이드 앱과 Chrome 페이지 두 가지예요.

```
PC 기본 출력(WASAPI loopback) -> relay.py
  ├─ 8778 TCP       -> adb reverse (USB) -> 안드로이드 앱 (AudioTrack 저지연)
  └─ 8777 WebSocket -> adb reverse (USB) -> 휴대폰 Chrome player.html (AudioWorklet)
                                               -> 스피커 또는 블루투스 헤드셋
```

| | 앱 | Chrome 페이지 |
|---|---|---|
| 설치 | APK 설치 필요 | 필요 없음 |
| 화면 꺼짐 | 계속 재생 (포그라운드 서비스) | 화면을 켜 둬야 함 |
| 시작 | `start.bat`이 자동으로 켬 | 화면을 한 번 눌러야 함 |
| 버퍼 | 20~150ms 조절 | 60ms 고정 |

## 준비 (PC)

- Windows, Python 3.13, adb
- PC에 소리 출력 장치가 하나는 있어야 해요. 모니터 HDMI 소리처럼 실제로 들리지 않는 장치여도 돼요.
- 휴대폰에서 USB 디버깅을 켜고 이 PC를 허용해 두세요.

```
python -m venv .venv
.venv\Scripts\python -m pip install -r requirements.txt
```

## 앱 빌드와 설치

Gradle 없이 SDK build-tools와 javac로 빌드해요. Android SDK(build-tools, platforms)와 JDK 17이 필요해요.

```
bash android/build.sh                 # android/build/phone-audio-relay.apk
ADB_INSTALL=1 bash android/build.sh   # 연결된 휴대폰에 설치까지
JAVA_BIN=/path/to/jdk17/bin bash android/build.sh
```

- 기본 경로: SDK는 `%LOCALAPPDATA%\Android\Sdk`, JDK는 `%LOCALAPPDATA%\jdk17`, 서명 키는 `~/.android/debug.keystore`예요.
- 아이콘은 `android/make_icon.py`로 다시 그릴 수 있어요(Pillow 필요).

## 쓰기

1. 휴대폰을 USB로 연결해요.
2. `start.bat`을 실행해요. 앱이 깔려 있으면 앱이 켜지면서 바로 받기 시작해요. 앱이 없으면 Chrome 페이지가 열리니 화면을 한 번 눌러요.

- `start.bat` 창을 닫으면 전송이 멈춰요. 서버가 이미 켜져 있으면 휴대폰 쪽만 다시 켜요.
- 앱은 알림에서 끌 수 있어요.
- 같은 Wi-Fi로 받으려면 PC에서 `relay.py --lan`을 실행하고, 앱의 PC 주소에 `PC IP:8778`을 넣어요. Windows 방화벽이 물어보면 허용해요.

## 지연

- 앱은 받아 둔 소리가 버퍼 + 30ms를 넘으면 그 묶음을 버리고, 브라우저는 200ms를 넘으면 버려요. 이렇게 지연이 늘어나지 않게 막아요.
- 화면에 보이는 지연 값은 휴대폰 안의 지연이에요. 여기에 블루투스 구간(보통 150~250ms)이 더 붙어요.
- 음악이나 강의는 괜찮지만, 영상은 입 모양이 어긋나고 게임에는 맞지 않아요.

## 앱 프로토콜 (8778)

처음에 `PCM1 <rate> <channels>\n` 한 줄을 보내고, 그 뒤로는 `[4바이트 길이, big endian][PCM s16le]` 묶음을 보내요. 길이 0은 1초마다 보내는 연결 확인이에요. 앱은 3초 동안 아무것도 못 받으면 다시 연결해요.
