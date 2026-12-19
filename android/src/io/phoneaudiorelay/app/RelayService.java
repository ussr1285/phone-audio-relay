package io.phoneaudiorelay.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTimestamp;
import android.media.AudioTrack;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;

/**
 * PC relay.py(8778)에서 PCM을 받아 AudioTrack으로 재생한다.
 * 포그라운드 서비스라 화면이 꺼져도 계속 재생된다.
 */
public class RelayService extends Service {
    static final String ACTION_STOP = "io.phoneaudiorelay.app.STOP";
    static final String EXTRA_ADDR = "addr";
    static final String EXTRA_TARGET_MS = "target_ms";
    private static final String CHANNEL = "relay";
    private static final int NOTI_ID = 1;

    // MainActivity가 0.3초마다 읽는다
    static volatile boolean running = false;
    static volatile String status = "꺼짐";
    static volatile int latencyMs = -1;
    static volatile int droppedMs = 0;

    private volatile boolean stopping = false;
    private volatile Socket socket;
    private Thread worker;
    private PowerManager.WakeLock wakeLock;
    private WifiManager.WifiLock wifiLock;
    private String host = "127.0.0.1";
    private int port = 8778;
    private int targetMs = 40;

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_STOP.equals(intent.getAction())) {
            stopSelf();
            return START_NOT_STICKY;
        }
        if (intent != null) {
            parseAddr(intent.getStringExtra(EXTRA_ADDR));
            targetMs = intent.getIntExtra(EXTRA_TARGET_MS, targetMs);
        }
        goForeground();
        if (worker == null) {
            running = true;
            stopping = false;
            PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "phoneaudiorelay:play");
            wakeLock.acquire();
            WifiManager wm = (WifiManager) getApplicationContext().getSystemService(Context.WIFI_SERVICE);
            if (wm != null) {
                wifiLock = wm.createWifiLock(WifiManager.WIFI_MODE_FULL_LOW_LATENCY, "phoneaudiorelay:wifi");
                wifiLock.acquire();
            }
            worker = new Thread(this::loop, "relay");
            worker.start();
        }
        return START_NOT_STICKY;
    }

    @Override
    public void onDestroy() {
        stopping = true;
        closeSocket();
        if (worker != null) {
            worker.interrupt();
            try { worker.join(1500); } catch (InterruptedException ignored) { }
        }
        if (wakeLock != null && wakeLock.isHeld()) wakeLock.release();
        if (wifiLock != null && wifiLock.isHeld()) wifiLock.release();
        running = false;
        status = "꺼짐";
        latencyMs = -1;
        super.onDestroy();
    }

    private void parseAddr(String addr) {
        if (addr == null || addr.trim().isEmpty()) return;
        addr = addr.trim();
        int i = addr.lastIndexOf(':');
        if (i > 0) {
            host = addr.substring(0, i);
            try { port = Integer.parseInt(addr.substring(i + 1)); } catch (NumberFormatException ignored) { }
        } else {
            host = addr;
        }
    }

    private void goForeground() {
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel(CHANNEL, "PC 소리 재생", NotificationManager.IMPORTANCE_LOW));
        PendingIntent open = PendingIntent.getActivity(this, 0,
                new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE);
        PendingIntent stop = PendingIntent.getService(this, 1,
                new Intent(this, RelayService.class).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE);
        Notification n = new Notification.Builder(this, CHANNEL)
                .setSmallIcon(android.R.drawable.ic_media_play)
                .setContentTitle("PC 소리 받는 중")
                .setContentText(host + ":" + port)
                .setContentIntent(open)
                .setOngoing(true)
                .addAction(new Notification.Action.Builder(null, "끄기", stop).build())
                .build();
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTI_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
        } else {
            startForeground(NOTI_ID, n);
        }
    }

    private void closeSocket() {
        Socket s = socket;
        if (s != null) {
            try { s.close(); } catch (IOException ignored) { }
        }
    }

    private void loop() {
        while (!stopping) {
            AudioTrack track = null;
            try {
                status = "PC 연결 중 (" + host + ":" + port + ")";
                Socket s = new Socket();
                socket = s;
                s.setTcpNoDelay(true);
                s.setReceiveBufferSize(64 * 1024);
                s.connect(new InetSocketAddress(host, port), 2000);
                s.setSoTimeout(3000); // 서버는 1초마다 연결 확인을 보낸다
                DataInputStream in = new DataInputStream(new BufferedInputStream(s.getInputStream(), 32 * 1024));

                String[] head = readLine(in).split(" ");
                if (head.length < 3 || !"PCM1".equals(head[0])) throw new IOException("서버 형식이 다름: " + head[0]);
                int rate = Integer.parseInt(head[1]);
                int ch = Integer.parseInt(head[2]);
                int bytesPerFrame = 2 * ch;
                int bytesPerMs = rate * bytesPerFrame / 1000;
                track = makeTrack(rate, ch, bytesPerMs);
                track.play();
                status = "받는 중 (" + rate + " Hz, " + host + ":" + port + ")";

                byte[] buf = new byte[64 * 1024];
                long written = 0;
                long dropped = 0;
                int n = 0;
                AudioTimestamp ts = new AudioTimestamp();
                while (!stopping) {
                    int len = in.readInt();
                    if (len == 0) continue; // 연결 확인
                    if (len < 0 || len > buf.length) throw new IOException("잘못된 길이 " + len);
                    in.readFully(buf, 0, len);
                    // 받아 둔 것이 목표보다 많이 쌓이면 이번 묶음을 버려 지연을 되돌린다
                    int backlog = in.available();
                    if (backlog > bytesPerMs * (targetMs + 30)) {
                        dropped += len;
                        droppedMs = (int) (dropped / bytesPerMs);
                        continue;
                    }
                    track.write(buf, 0, len);
                    written += len / bytesPerFrame;
                    if (++n % 25 == 0) {
                        long pending = 0;
                        if (track.getTimestamp(ts)) pending = Math.max(0, written - ts.framePosition);
                        latencyMs = (int) (pending * 1000 / rate) + backlog / bytesPerMs;
                    }
                }
            } catch (SocketTimeoutException e) {
                status = "PC에서 소리가 안 옴, 다시 연결 중";
            } catch (Exception e) {
                if (!stopping) status = "PC 기다리는 중: " + e.getMessage();
            } finally {
                closeSocket();
                if (track != null) {
                    try { track.stop(); } catch (Exception ignored) { }
                    track.release();
                }
                latencyMs = -1;
            }
            if (!stopping) {
                try { Thread.sleep(1000); } catch (InterruptedException e) { break; }
            }
        }
    }

    private AudioTrack makeTrack(int rate, int ch, int bytesPerMs) {
        int mask = ch == 1 ? AudioFormat.CHANNEL_OUT_MONO : AudioFormat.CHANNEL_OUT_STEREO;
        int min = AudioTrack.getMinBufferSize(rate, mask, AudioFormat.ENCODING_PCM_16BIT);
        return new AudioTrack.Builder()
                .setAudioAttributes(new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build())
                .setAudioFormat(new AudioFormat.Builder()
                        .setSampleRate(rate)
                        .setChannelMask(mask)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .build())
                .setBufferSizeInBytes(Math.max(min, bytesPerMs * targetMs))
                .setTransferMode(AudioTrack.MODE_STREAM)
                .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
                .build();
    }

    private static String readLine(DataInputStream in) throws IOException {
        StringBuilder sb = new StringBuilder();
        int c;
        while ((c = in.read()) != -1 && c != '\n') {
            sb.append((char) c);
            if (sb.length() > 100) throw new IOException("머리줄이 너무 김");
        }
        if (c == -1) throw new IOException("서버가 연결을 닫음");
        return sb.toString().trim();
    }
}
