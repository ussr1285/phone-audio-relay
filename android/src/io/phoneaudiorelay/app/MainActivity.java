package io.phoneaudiorelay.app;

import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;

public class MainActivity extends Activity {
    private static final String DEFAULT_ADDR = "127.0.0.1:8778";
    private SharedPreferences prefs;
    private TextView statusView, latencyView, bufferLabel;
    private EditText addrView;
    private SeekBar bufferBar;
    private Button toggle;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            refresh();
            ui.postDelayed(this, 300);
        }
    };

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        prefs = getSharedPreferences("relay", MODE_PRIVATE);
        setContentView(buildUi());
        if (Build.VERSION.SDK_INT >= 33) {
            requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 1);
        }
        handleAutostart(getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        handleAutostart(intent);
    }

    // PC의 start.bat 이 adb로 "--ez autostart true" 를 붙여 연다
    private void handleAutostart(Intent intent) {
        if (intent != null && intent.getBooleanExtra("autostart", false) && !RelayService.running) {
            start();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        ui.post(tick);
    }

    @Override
    protected void onPause() {
        super.onPause();
        ui.removeCallbacks(tick);
    }

    private int targetMs() {
        return 20 + bufferBar.getProgress() * 10;
    }

    private void start() {
        String addr = addrView.getText().toString().trim();
        if (addr.isEmpty()) addr = DEFAULT_ADDR;
        prefs.edit().putString("addr", addr).putInt("buffer", bufferBar.getProgress()).apply();
        Intent i = new Intent(this, RelayService.class)
                .putExtra(RelayService.EXTRA_ADDR, addr)
                .putExtra(RelayService.EXTRA_TARGET_MS, targetMs());
        startForegroundService(i);
        RelayService.running = true;
        refresh();
    }

    private void stop() {
        stopService(new Intent(this, RelayService.class));
        RelayService.running = false;
        refresh();
    }

    private void refresh() {
        boolean on = RelayService.running;
        toggle.setText(on ? "끄기" : "켜기");
        toggle.setBackgroundColor(on ? Color.rgb(0x5a, 0x24, 0x24) : Color.rgb(0x1d, 0x5b, 0x3a));
        statusView.setText(RelayService.status);
        int ms = RelayService.latencyMs;
        latencyView.setText(ms < 0 ? "휴대폰 안 지연: -"
                : "휴대폰 안 지연: " + ms + " ms   (버린 소리 " + RelayService.droppedMs + " ms)");
        addrView.setEnabled(!on);
        bufferBar.setEnabled(!on);
    }

    private LinearLayout buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.rgb(0x11, 0x11, 0x11));
        int pad = dp(24);
        root.setPadding(pad, dp(48), pad, pad);

        root.addView(text("PC 소리", 30, Color.WHITE));
        root.addView(text("PC에서 relay.py 를 켜면 PC 소리가 이 휴대폰으로 나와요. "
                + "블루투스 헤드셋을 휴대폰에 연결해 두면 헤드셋으로 들려요.", 15, Color.LTGRAY));

        root.addView(space(20));
        root.addView(text("PC 주소", 14, Color.GRAY));
        addrView = new EditText(this);
        addrView.setText(prefs.getString("addr", DEFAULT_ADDR));
        addrView.setTextColor(Color.WHITE);
        addrView.setSingleLine(true);
        addrView.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        root.addView(addrView);
        root.addView(text("USB: 127.0.0.1:8778 (PC가 adb reverse 를 해 줌)\n"
                + "Wi-Fi: PC IP:8778 (PC에서 relay.py --lan)", 13, Color.GRAY));

        root.addView(space(16));
        bufferLabel = text("", 14, Color.GRAY);
        root.addView(bufferLabel);
        bufferBar = new SeekBar(this);
        bufferBar.setMax(13); // 20 ~ 150 ms
        bufferBar.setProgress(prefs.getInt("buffer", 2));
        bufferBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int p, boolean user) { updateBufferLabel(); }
            @Override public void onStartTrackingTouch(SeekBar s) { }
            @Override public void onStopTrackingTouch(SeekBar s) { }
        });
        root.addView(bufferBar);
        updateBufferLabel();

        root.addView(space(24));
        toggle = new Button(this);
        toggle.setTextColor(Color.WHITE);
        toggle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 24);
        toggle.setOnClickListener(v -> { if (RelayService.running) stop(); else start(); });
        root.addView(toggle, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(88)));

        root.addView(space(24));
        statusView = text("", 16, Color.WHITE);
        root.addView(statusView);
        latencyView = text("", 15, Color.LTGRAY);
        root.addView(latencyView);
        root.addView(space(12));
        root.addView(text("휴대폰 안 지연에 블루투스 구간(보통 150~250 ms)이 더 붙어요. "
                + "화면을 꺼도 계속 재생되고, 알림에서 끌 수 있어요.", 13, Color.GRAY));
        refreshLater();
        return root;
    }

    private void refreshLater() {
        ui.post(this::refresh);
    }

    private void updateBufferLabel() {
        bufferLabel.setText("버퍼 " + targetMs() + " ms (작을수록 빠르고, 끊기면 키우세요)");
    }

    private TextView text(String s, int sp, int color) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(color);
        t.setGravity(Gravity.START);
        t.setLineSpacing(0, 1.2f);
        return t;
    }

    private android.view.View space(int h) {
        android.view.View v = new android.view.View(this);
        v.setLayoutParams(new LinearLayout.LayoutParams(1, dp(h)));
        return v;
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }
}
