# phone-audio-relay

소리 장치나 블루투스가 없는 Windows PC의 소리를 USB로 연결한 Android 휴대폰에 보내요.
휴대폰은 Chrome 페이지로 소리를 재생하고, 휴대폰에 블루투스 헤드셋이 연결돼 있으면 그 헤드셋으로 나가요.
휴대폰에 앱을 깔 필요가 없어요.

```
PC 기본 출력(WASAPI loopback) -> relay.py (WebSocket, 127.0.0.1:8777)
  -> adb reverse (USB) -> 휴대폰 Chrome player.html (AudioWorklet) -> 스피커 또는 블루투스 헤드셋
```

## 준비

- Windows, Python 3.13, adb
- PC에 소리 출력 장치가 하나는 있어야 해요. 모니터 HDMI 소리처럼 실제로 들리지 않는 장치여도 돼요.
- 휴대폰에서 USB 디버깅을 켜고 이 PC를 허용해 두세요.

```
python -m venv .venv
.venv\Scripts\python -m pip install -r requirements.txt
```

## 쓰기

1. 휴대폰을 USB로 연결해요.
2. `start.bat`을 실행해요. 휴대폰 Chrome에 페이지가 열려요.
3. 휴대폰 화면을 한 번 눌러요. 재생은 화면을 눌러야 시작돼요(브라우저 규칙).

- `start.bat` 창을 닫으면 전송이 멈춰요.
- 서버가 이미 켜져 있을 때 `start.bat`을 다시 실행하면 휴대폰 페이지만 다시 열어요.
- 페이지가 열려 있는 동안은 휴대폰 화면이 꺼지지 않게 해 둬요. 화면이 꺼지면 재생이 멈출 수 있어요.

## 지연

- 휴대폰 버퍼는 60ms를 목표로 하고, 200ms를 넘으면 오래된 소리를 버려 지연을 되돌려요(`player.html`의 `target`, `max`).
- 페이지에 보이는 지연 값은 휴대폰 버퍼와 Chrome 출력 지연만 더한 값이에요.
  여기에 블루투스 구간(보통 150~250ms)이 더 붙어요. 그래서 전용 앱으로 바꿔도 줄어드는 건 수십 ms 정도예요.
- 음악이나 강의는 괜찮지만, 영상은 입 모양이 어긋나고 게임에는 맞지 않아요.
