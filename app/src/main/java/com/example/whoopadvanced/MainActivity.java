package com.example.whoopadvanced;

import android.Manifest;
import android.app.Activity;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCallback;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothGattDescriptor;
import android.bluetooth.BluetoothGattService;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothProfile;
import android.bluetooth.BluetoothStatusCodes;
import android.bluetooth.le.BluetoothLeScanner;
import android.bluetooth.le.ScanCallback;
import android.bluetooth.le.ScanResult;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.SoundPool;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelUuid;
import android.os.PowerManager;
import android.provider.Settings;
import android.text.InputType;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextPaint;
import android.text.TextUtils;
import android.text.style.ForegroundColorSpan;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

public class MainActivity extends Activity {
    private static final String TAG = "WhoopAdvanced";
    private static final String PREFS = "whoop_advanced";
    private static final String NOTIFICATION_CHANNEL_ID = "zone2_trainer";
    private static final int NOTIFICATION_ID = 2202;
    private static final int REQUEST_BLUETOOTH_PERMISSIONS = 1001;
    private static final int REQUEST_ENABLE_BLUETOOTH = 1002;
    private static final int REQUEST_NOTIFICATION_PERMISSION = 1003;
    private static final int SETTINGS_VERSION = 3;
    private static final long ALERT_COOLDOWN_MS = 15_000;
    private static final long AUDIO_CUE_LOCK_MS = 3_000;
    private static final long FOREGROUND_SERVICE_UPDATE_MS = 5_000;
    private static final long WORKOUT_TICK_MS = 1_000;
    private static final long ONE_MINUTE_MS = 60_000;
    private static final long FOUR_BY_FOUR_INTERVAL_MS = 4 * ONE_MINUTE_MS;
    private static final long FOUR_BY_FOUR_RECOVERY_MS = 3 * ONE_MINUTE_MS;
    private static final long FOUR_BY_FOUR_COOLDOWN_MS = 5 * ONE_MINUTE_MS;

    private static final UUID HEART_RATE_SERVICE_UUID =
            UUID.fromString("0000180d-0000-1000-8000-00805f9b34fb");
    private static final UUID HEART_RATE_MEASUREMENT_UUID =
            UUID.fromString("00002a37-0000-1000-8000-00805f9b34fb");
    private static final UUID CLIENT_CHARACTERISTIC_CONFIG_UUID =
            UUID.fromString("00002902-0000-1000-8000-00805f9b34fb");

    private enum Screen {
        HOME,
        TRAINER,
        FOUR_BY_FOUR,
        ME
    }

    private enum ActiveWorkout {
        NONE,
        ZONE2,
        NORWEGIAN_4X4
    }

    private enum FourByFourPhase {
        WARMUP,
        INTERVAL,
        RECOVERY,
        COOLDOWN
    }

    private enum HrState {
        UNKNOWN,
        BELOW,
        IN_ZONE,
        ABOVE
    }

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final Set<String> seenDeviceKeys = new HashSet<>();
    private final SimpleDateFormat timeFormat = new SimpleDateFormat("HH:mm:ss", Locale.US);
    private final StringBuilder logBuffer = new StringBuilder();
    private final String instanceId = Integer.toHexString(System.identityHashCode(this));

    private SharedPreferences prefs;
    private FrameLayout root;
    private LinearLayout content;
    private Screen currentScreen = Screen.HOME;

    private BluetoothAdapter bluetoothAdapter;
    private BluetoothLeScanner scanner;
    private BluetoothGatt bluetoothGatt;
    private boolean scanning;
    private boolean streaming;
    private boolean manualDisconnect;
    private boolean reconnecting;

    private SoundPool soundPool;
    private AudioManager audioManager;
    private AudioFocusRequest audioFocusRequest;
    private final AudioManager.OnAudioFocusChangeListener audioFocusChangeListener =
            focusChange -> log("Audio focus changed: " + audioFocusName(focusChange)
                    + ", interactive=" + isDeviceInteractive() + ".");
    private int slowSoundId;
    private int fasterSoundId;
    private int correctSoundId;
    private int loadedSoundCount;
    private int loadedSoundTarget;
    private final java.util.Map<Integer, Integer> soundIds = new java.util.HashMap<>();
    private boolean alertInProgress;
    private String pendingAudioCueReason;
    private int pendingAudioCueResourceId;
    private long lastOutOfZoneAlertAt;
    private long lastForegroundServiceUpdateAt;
    private HrState lastHrState = HrState.UNKNOWN;

    private int lastBpm = -1;
    private String status = "Idle";
    private String deviceName = "WHOOP Broadcast";
    private String displayName = "Runner";
    private int zone0High = 50;
    private int zone1Low = 50;
    private int zone2Low = 60;
    private int zone2High = 75;
    private int zone3High = 95;
    private int zone4High = 115;
    private int fourByFourMaxHr = 0;
    private int fourByFourWarmupMinutes = 10;
    private ActiveWorkout activeWorkout = ActiveWorkout.NONE;
    private FourByFourPhase fourByFourPhase = FourByFourPhase.WARMUP;
    private int fourByFourIntervalIndex = 0;
    private long fourByFourPhaseStartedAt = 0;
    private String fourByFourDirective = "Ready";
    private final Set<String> fourByFourPlayedCues = new HashSet<>();
    private long lastFourByFourHrCueAt;
    private long lastFourByFourPhaseCueAt;
    private String lastFourByFourHrBand = "";

    private TextView logText;
    private TextView homeBpmText;
    private TextView homeStateText;
    private GaugeView gaugeView;
    private TextView trainerBpmText;
    private TextView trainerStateText;
    private LinearLayout trainerZonesList;
    private TextView trainerActionButton;
    private TextView fourByFourPhaseText;
    private TextView fourByFourTimerText;
    private TextView fourByFourBpmText;
    private TextView fourByFourTargetText;
    private TextView fourByFourDirectiveText;
    private TextView fourByFourReadyText;
    private TextView fourByFourActionButton;

    private final Runnable reconnectRunnable = () -> {
        if (manualDisconnect || hasActiveConnection() || scanning) {
            reconnecting = false;
            updateNotification();
            refreshVisible();
            return;
        }
        log("Reconnect scan starting after unexpected GATT disconnect.");
        reconnecting = false;
        onConnectClicked();
    };

    private final Runnable workoutTickRunnable = new Runnable() {
        @Override
        public void run() {
            if (activeWorkout == ActiveWorkout.NORWEGIAN_4X4) {
                tickFourByFourWorkout();
                mainHandler.postDelayed(this, WORKOUT_TICK_MS);
            }
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        configureWindow();
        prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        loadSettings();
        setupNotificationChannel();

        BluetoothManager bluetoothManager = (BluetoothManager) getSystemService(Context.BLUETOOTH_SERVICE);
        bluetoothAdapter = bluetoothManager == null ? null : bluetoothManager.getAdapter();
        setupSoundPool();
        buildRoot();
        renderHome();
        if (activeWorkout == ActiveWorkout.NORWEGIAN_4X4) {
            startWorkoutTicker();
        }

        log("App started. instance=" + instanceId + ". Put WHOOP into HR Broadcast mode first, then open Zone2Trainer.");
        log("Zone 2 active range: " + zone2Low + "-" + zone2High + " bpm.");
        log("Cues: below=faster.mp3, above=slow.mp3, return=correct.mp3.");
        requestNotificationPermissionIfNeeded();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        log("onNewIntent. Reusing instance=" + instanceId
                + ", streaming=" + streaming
                + ", scanning=" + scanning
                + ", activeGatt=" + hasActiveConnection() + ".");
        refreshVisible();
    }

    @Override
    protected void onResume() {
        super.onResume();
        log("onResume. instance=" + instanceId
                + ", streaming=" + streaming
                + ", scanning=" + scanning
                + ", activeGatt=" + hasActiveConnection()
                + ", interactive=" + isDeviceInteractive() + ".");
        refreshStateViews();
        updateNotification();
    }

    @Override
    protected void onPause() {
        log("onPause. instance=" + instanceId
                + ", streaming=" + streaming
                + ", scanning=" + scanning
                + ", activeGatt=" + hasActiveConnection()
                + ", interactive=" + isDeviceInteractive() + ".");
        super.onPause();
    }

    @Override
    protected void onStop() {
        log("onStop. instance=" + instanceId
                + ", streaming=" + streaming
                + ", scanning=" + scanning
                + ", activeGatt=" + hasActiveConnection()
                + ", interactive=" + isDeviceInteractive() + ".");
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        log("onDestroy. instance=" + instanceId + ".");
        manualDisconnect = true;
        reconnecting = false;
        mainHandler.removeCallbacks(reconnectRunnable);
        mainHandler.removeCallbacks(workoutTickRunnable);
        super.onDestroy();
        stopScan();
        closeGatt();
        releaseAudio();
        cancelNotification();
        stopTrainingForegroundService("Activity destroyed");
    }

    @Override
    public void onBackPressed() {
        if (currentScreen != Screen.HOME) {
            showScreen(Screen.HOME);
            return;
        }
        super.onBackPressed();
    }

    private void configureWindow() {
        Window window = getWindow();
        window.setStatusBarColor(Color.rgb(10, 6, 18));
        window.setNavigationBarColor(Color.rgb(10, 6, 18));
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            window.getDecorView().setSystemUiVisibility(0);
        }
    }

    private void buildRoot() {
        root = new FrameLayout(this);
        root.setBackgroundColor(COLOR_BG);
        root.addView(new AuroraView(this), new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        int side = dp(22);
        content.setPadding(side, dp(18), side, dp(46));
        root.addView(content, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        setContentView(root);
    }

    private void showScreen(Screen screen) {
        currentScreen = screen;
        if (screen == Screen.HOME) {
            renderHome();
        } else if (screen == Screen.TRAINER) {
            renderTrainer();
        } else if (screen == Screen.FOUR_BY_FOUR) {
            renderFourByFour();
        } else {
            renderMe();
        }
    }

    private void clearContent() {
        content.removeAllViews();
        logText = null;
        homeBpmText = null;
        homeStateText = null;
        gaugeView = null;
        trainerBpmText = null;
        trainerStateText = null;
        trainerZonesList = null;
        trainerActionButton = null;
        fourByFourPhaseText = null;
        fourByFourTimerText = null;
        fourByFourBpmText = null;
        fourByFourTargetText = null;
        fourByFourDirectiveText = null;
        fourByFourReadyText = null;
        fourByFourActionButton = null;
    }

    private void renderHome() {
        clearContent();

        LinearLayout top = row();
        LinearLayout greet = column();
        greet.addView(label("GOOD RUN", 11, 0x88FFFFFF, 0.18f));
        TextView greetName = text(displayName + ".", 22, Color.WHITE, Typeface.BOLD);
        greetName.setLetterSpacing(-0.01f);
        greet.addView(greetName);
        top.addView(greet, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        top.addView(avatar(displayName));
        content.addView(top);

        // Hero — two-line, gradient accent on second line
        LinearLayout heroCol = column();
        LinearLayout.LayoutParams heroParams = matchWrap();
        heroParams.setMargins(0, dp(28), 0, 0);
        content.addView(heroCol, heroParams);
        TextView h1 = text("Let's do an", 38, Color.WHITE, Typeface.NORMAL);
        h1.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
        h1.setLineSpacing(0, 0.96f);
        h1.setLetterSpacing(-0.025f);
        heroCol.addView(h1);
        GradientTextView h2 = new GradientTextView(this);
        h2.setText("easy one today.");
        h2.setTextSize(38);
        h2.setTextColor(Color.WHITE);
        h2.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
        h2.setLetterSpacing(-0.025f);
        h2.setLineSpacing(0, 0.96f);
        h2.setIncludeFontPadding(false);
        heroCol.addView(h2);

        boolean activeConnection = hasActiveConnection();

        LinearLayout connect = activeConnection
                ? glassPanelTinted(22, COLOR_GOOD)
                : glassPanel(22);
        connect.setOrientation(LinearLayout.HORIZONTAL);
        connect.setGravity(Gravity.CENTER_VERTICAL);
        connect.setPadding(dp(16), dp(16), dp(18), dp(16));
        connect.setOnClickListener(view -> onHomeConnectClicked());
        LinearLayout.LayoutParams connectParams = matchWrap();
        connectParams.setMargins(0, dp(24), 0, 0);
        content.addView(connect, connectParams);

        TextView live = miniRing(activeConnection ? "LIVE" : "BLE",
                activeConnection ? COLOR_GOOD : COLOR_BLUE, 60);
        connect.addView(live);
        LinearLayout connectCopy = column();
        LinearLayout.LayoutParams copyParams = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        copyParams.setMargins(dp(14), 0, dp(12), 0);
        connect.addView(connectCopy, copyParams);
        connectCopy.addView(label(activeConnection ? "BROADCASTING" : "WHOOP BROADCAST",
                10, activeConnection ? COLOR_GOOD : 0x88FFFFFF, 0.2f));
        TextView connectTitle = text(homeConnectTitle(), 16, Color.WHITE, Typeface.BOLD);
        connectTitle.setLetterSpacing(-0.005f);
        connectCopy.addView(connectTitle);
        connectCopy.addView(label(homeConnectSubtitle(), 12, 0x99FFFFFF));
        LinearLayout bpmBox = column();
        bpmBox.setGravity(Gravity.RIGHT);
        homeBpmText = text(lastBpmText(), 32, Color.WHITE, Typeface.NORMAL);
        homeBpmText.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
        homeBpmText.setLetterSpacing(-0.04f);
        homeBpmText.setGravity(Gravity.RIGHT);
        bpmBox.addView(homeBpmText);
        TextView bpmLabel = label(lastBpm > 0 ? "BPM" : "TAP", 10, 0x99FFFFFF, 0.18f);
        bpmLabel.setGravity(Gravity.RIGHT);
        bpmBox.addView(bpmLabel);
        connect.addView(bpmBox);

        if (activeConnection) {
            LinearLayout disconnect = glassPanel(18);
            disconnect.setOrientation(LinearLayout.HORIZONTAL);
            disconnect.setGravity(Gravity.CENTER_VERTICAL);
            disconnect.setPadding(dp(14), dp(12), dp(16), dp(12));
            disconnect.setOnClickListener(view -> onHomeConnectClicked());
            LinearLayout.LayoutParams disconnectParams = matchWrap();
            disconnectParams.setMargins(0, dp(10), 0, 0);
            content.addView(disconnect, disconnectParams);

            TextView stopIcon = text("■", 14, COLOR_PINK, Typeface.BOLD);
            stopIcon.setGravity(Gravity.CENTER);
            stopIcon.setMinWidth(dp(38));
            stopIcon.setMinHeight(dp(38));
            GradientDrawable stopBg = new GradientDrawable();
            stopBg.setColor(0x22FF5D8F);
            stopBg.setStroke(dp(1), 0x55FF5D8F);
            stopBg.setShape(GradientDrawable.OVAL);
            stopIcon.setBackground(stopBg);
            stopIcon.setShadowLayer(dp(8), 0, 0, 0x88FF5D8F);
            disconnect.addView(stopIcon);

            LinearLayout disconnectCopy = column();
            LinearLayout.LayoutParams dcParams = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
            dcParams.setMargins(dp(14), 0, dp(8), 0);
            disconnect.addView(disconnectCopy, dcParams);
            TextView dcTitle = text("Disconnect from WHOOP", 14, Color.WHITE, Typeface.BOLD);
            dcTitle.setLetterSpacing(-0.005f);
            disconnectCopy.addView(dcTitle);
            disconnectCopy.addView(label("Stops the broadcast and clears the notification", 11, 0x88FFFFFF));

            TextView dcChev = text("›", 22, 0x99FFFFFF, Typeface.NORMAL);
            dcChev.setPadding(dp(6), 0, dp(2), dp(4));
            disconnect.addView(dcChev);
        }

        LinearLayout toolHeader = row();
        LinearLayout.LayoutParams toolHeaderParams = matchWrap();
        toolHeaderParams.setMargins(dp(2), dp(30), dp(2), dp(12));
        content.addView(toolHeader, toolHeaderParams);
        TextView toolsTitle = text("Tools", 19, Color.WHITE, Typeface.BOLD);
        toolsTitle.setLetterSpacing(-0.01f);
        toolHeader.addView(toolsTitle, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        toolHeader.addView(label(activeWorkout == ActiveWorkout.NONE ? "READY" : "1 ACTIVE", 10, 0x99FFFFFF, 0.2f));

        content.addView(toolCard("Zone2Trainer", "Easy aerobic HR guardrails", "Z2",
                true, toolStatus(ActiveWorkout.ZONE2),
                view -> showScreen(Screen.TRAINER)));
        content.addView(toolCard("Norwegian 4x4", "Audio-guided VO2 max intervals", "4x4",
                true, toolStatus(ActiveWorkout.NORWEGIAN_4X4),
                view -> showScreen(Screen.FOUR_BY_FOUR)));
        content.addView(toolCard("Recovery Lens", "Future personal WHOOP experiment", "+", false, "SOON", null));

        addWeightSpacer();
        content.addView(bottomNav(Screen.HOME));
        refreshStateViews();
    }

    private void renderTrainer() {
        clearContent();

        LinearLayout top = row();
        TextView back = roundButton("<");
        back.setOnClickListener(view -> showScreen(Screen.HOME));
        top.addView(back);
        TextView title = text("Zone2Trainer", 15, Color.WHITE, Typeface.BOLD);
        title.setGravity(Gravity.CENTER);
        top.addView(title, new LinearLayout.LayoutParams(0, dp(42), 1));
        TextView more = roundButton("...");
        more.setOnClickListener(view -> showScreen(Screen.ME));
        top.addView(more);
        content.addView(top);

        FrameLayout gaugeWrap = new FrameLayout(this);
        LinearLayout.LayoutParams gaugeWrapParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(320));
        gaugeWrapParams.setMargins(0, dp(18), 0, 0);
        content.addView(gaugeWrap, gaugeWrapParams);
        gaugeView = new GaugeView(this);
        gaugeView.setValues(lastBpm, currentHrState(), zone2Low, zone2High);
        FrameLayout.LayoutParams gaugeParams = new FrameLayout.LayoutParams(dp(300), dp(300), Gravity.CENTER);
        gaugeWrap.addView(gaugeView, gaugeParams);

        LinearLayout center = column();
        center.setGravity(Gravity.CENTER_HORIZONTAL);
        FrameLayout.LayoutParams centerParams = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER);
        gaugeWrap.addView(center, centerParams);
        TextView liveLabel = label("LIVE", 11, 0x99FFFFFF, 0.22f);
        liveLabel.setGravity(Gravity.CENTER);
        center.addView(liveLabel);
        HrState initState = currentHrState();
        trainerBpmText = text(lastBpm > 0 ? String.valueOf(lastBpm) : "--", 104, colorForState(initState), Typeface.NORMAL);
        trainerBpmText.setGravity(Gravity.CENTER);
        trainerBpmText.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
        trainerBpmText.setLetterSpacing(-0.05f);
        trainerBpmText.setIncludeFontPadding(false);
        trainerBpmText.setShadowLayer(dp(22), 0, 0, glowForState(initState));
        LinearLayout.LayoutParams bpmCenterParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        bpmCenterParams.gravity = Gravity.CENTER_HORIZONTAL;
        bpmCenterParams.topMargin = dp(2);
        bpmCenterParams.bottomMargin = dp(2);
        center.addView(trainerBpmText, bpmCenterParams);
        TextView bpmUnit = label("BPM", 13, 0x99FFFFFF, 0.22f);
        bpmUnit.setGravity(Gravity.CENTER);
        center.addView(bpmUnit);

        trainerStateText = zonePill(currentHrState());
        LinearLayout.LayoutParams pillParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        pillParams.gravity = Gravity.CENTER_HORIZONTAL;
        pillParams.topMargin = dp(6);
        content.addView(trainerStateText, pillParams);

        LinearLayout zonePanel = glassPanel(22);
        zonePanel.setOrientation(LinearLayout.VERTICAL);
        zonePanel.setPadding(dp(18), dp(18), dp(18), dp(16));
        LinearLayout.LayoutParams zoneParams = matchWrap();
        zoneParams.setMargins(0, dp(24), 0, 0);
        content.addView(zonePanel, zoneParams);
        LinearLayout zoneHead = row();
        zoneHead.addView(label("AEROBIC ZONES", 11, 0x88FFFFFF), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        zoneHead.addView(label("3 SHOWN", 11, Color.WHITE));
        zonePanel.addView(zoneHead);
        trainerZonesList = column();
        LinearLayout.LayoutParams zonesListParams = matchWrap();
        zonesListParams.setMargins(0, dp(14), 0, 0);
        zonePanel.addView(trainerZonesList, zonesListParams);

        LinearLayout cueButtons = row();
        LinearLayout.LayoutParams cueParams = matchWrap();
        cueParams.setMargins(0, dp(14), 0, 0);
        zonePanel.addView(cueButtons, cueParams);
        cueButtons.addView(cueButton("Faster", R.raw.faster), new LinearLayout.LayoutParams(0, dp(44), 1));
        LinearLayout.LayoutParams middle = new LinearLayout.LayoutParams(0, dp(44), 1);
        middle.setMargins(dp(8), 0, dp(8), 0);
        cueButtons.addView(cueButton("Correct", R.raw.correct), middle);
        cueButtons.addView(cueButton("Slow", R.raw.slow), new LinearLayout.LayoutParams(0, dp(44), 1));

        trainerActionButton = ctaButton(zone2ActionLabel(), activeWorkout == ActiveWorkout.ZONE2 || hasActiveConnection());
        trainerActionButton.setOnClickListener(view -> onZone2ActionClicked());
        LinearLayout.LayoutParams ctaParams = matchWrap();
        ctaParams.setMargins(0, dp(14), 0, 0);
        content.addView(trainerActionButton, ctaParams);

        addDebugLogPanel();
        refreshStateViews();
    }

    private void renderFourByFour() {
        clearContent();

        LinearLayout top = row();
        TextView back = roundButton("<");
        back.setOnClickListener(view -> showScreen(Screen.HOME));
        top.addView(back);
        TextView title = text("Norwegian 4x4", 15, Color.WHITE, Typeface.BOLD);
        title.setGravity(Gravity.CENTER);
        top.addView(title, new LinearLayout.LayoutParams(0, dp(42), 1));
        TextView more = roundButton("...");
        more.setOnClickListener(view -> showScreen(Screen.ME));
        top.addView(more);
        content.addView(top);

        LinearLayout hero = column();
        hero.setGravity(Gravity.CENTER_HORIZONTAL);
        LinearLayout.LayoutParams heroParams = matchWrap();
        heroParams.setMargins(0, dp(34), 0, 0);
        content.addView(hero, heroParams);

        fourByFourPhaseText = label(fourByFourPhaseLabel(), 12, COLOR_GOOD, 0.22f);
        fourByFourPhaseText.setGravity(Gravity.CENTER);
        hero.addView(fourByFourPhaseText);

        fourByFourTimerText = text(fourByFourTimerLabel(), 74, Color.WHITE, Typeface.NORMAL);
        fourByFourTimerText.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
        fourByFourTimerText.setLetterSpacing(-0.04f);
        fourByFourTimerText.setGravity(Gravity.CENTER);
        fourByFourTimerText.setIncludeFontPadding(false);
        hero.addView(fourByFourTimerText);

        fourByFourDirectiveText = zonePill(HrState.UNKNOWN);
        styleWorkoutPill(fourByFourDirectiveText, fourByFourDirective, directiveColor());
        LinearLayout.LayoutParams directiveParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        directiveParams.gravity = Gravity.CENTER_HORIZONTAL;
        directiveParams.topMargin = dp(12);
        hero.addView(fourByFourDirectiveText, directiveParams);

        LinearLayout livePanel = glassPanel(22);
        livePanel.setOrientation(LinearLayout.VERTICAL);
        livePanel.setPadding(dp(18), dp(18), dp(18), dp(18));
        LinearLayout.LayoutParams liveParams = matchWrap();
        liveParams.setMargins(0, dp(30), 0, 0);
        content.addView(livePanel, liveParams);

        LinearLayout liveRow = row();
        livePanel.addView(liveRow);
        LinearLayout bpmCol = column();
        bpmCol.addView(label("LIVE BPM", 10, 0x88FFFFFF, 0.18f));
        fourByFourBpmText = text(lastBpmText(), 44, Color.WHITE, Typeface.NORMAL);
        fourByFourBpmText.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
        fourByFourBpmText.setLetterSpacing(-0.04f);
        bpmCol.addView(fourByFourBpmText);
        liveRow.addView(bpmCol, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));

        LinearLayout modeCol = column();
        modeCol.setGravity(Gravity.RIGHT);
        modeCol.addView(label("STATUS", 10, 0x88FFFFFF, 0.18f));
        fourByFourReadyText = text(fourByFourReadyLabel(), 15, fourByFourReadyColor(), Typeface.BOLD);
        fourByFourReadyText.setGravity(Gravity.RIGHT);
        modeCol.addView(fourByFourReadyText);
        liveRow.addView(modeCol);

        fourByFourTargetText = label(fourByFourTargetLabel(), 13, 0xCCFFFFFF);
        LinearLayout.LayoutParams targetParams = matchWrap();
        targetParams.setMargins(0, dp(14), 0, 0);
        livePanel.addView(fourByFourTargetText, targetParams);

        LinearLayout preview = glassPanel(18);
        preview.setOrientation(LinearLayout.VERTICAL);
        preview.setPadding(dp(16), dp(14), dp(16), dp(14));
        LinearLayout.LayoutParams previewParams = matchWrap();
        previewParams.setMargins(0, dp(14), 0, 0);
        content.addView(preview, previewParams);
        preview.addView(label("4X4 SETTINGS", 10, 0x88FFFFFF, 0.18f));
        preview.addView(label(fourByFourSettingsSummary(), 13, 0xCCFFFFFF));

        fourByFourActionButton = ctaButton(fourByFourActionLabel(), activeWorkout == ActiveWorkout.NORWEGIAN_4X4 || canStartFourByFour());
        fourByFourActionButton.setOnClickListener(view -> onFourByFourActionClicked());
        LinearLayout.LayoutParams actionParams = matchWrap();
        actionParams.setMargins(0, dp(16), 0, 0);
        content.addView(fourByFourActionButton, actionParams);

        addWeightSpacer();
        content.addView(bottomNav(Screen.HOME));
        refreshStateViews();
    }

    private void renderMe() {
        clearContent();

        LinearLayout top = row();
        TextView back = roundButton("<");
        back.setOnClickListener(view -> showScreen(Screen.HOME));
        LinearLayout.LayoutParams backParams = new LinearLayout.LayoutParams(dp(42), dp(42));
        backParams.setMargins(0, 0, dp(12), 0);
        top.addView(back, backParams);
        LinearLayout titleCol = column();
        titleCol.addView(label("PROFILE", 11, 0x88FFFFFF, 0.22f));
        TextView meTitle = text("Me", 30, Color.WHITE, Typeface.BOLD);
        meTitle.setLetterSpacing(-0.02f);
        titleCol.addView(meTitle);
        top.addView(titleCol, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        TextView save = gradientPill("Save");
        top.addView(save);
        content.addView(top);

        LinearLayout profile = glassPanel(22);
        profile.setOrientation(LinearLayout.HORIZONTAL);
        profile.setGravity(Gravity.CENTER_VERTICAL);
        profile.setPadding(dp(16), dp(16), dp(16), dp(16));
        LinearLayout.LayoutParams profileParams = matchWrap();
        profileParams.setMargins(0, dp(22), 0, 0);
        content.addView(profile, profileParams);
        profile.addView(avatar(displayName));
        LinearLayout profileCopy = column();
        LinearLayout.LayoutParams profileCopyParams = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        profileCopyParams.setMargins(dp(14), 0, 0, 0);
        profile.addView(profileCopy, profileCopyParams);
        profileCopy.addView(label("DISPLAY NAME", 10, 0x88FFFFFF));
        EditText nameInput = editText(displayName, false);
        profileCopy.addView(nameInput);

        LinearLayout section = row();
        LinearLayout.LayoutParams sectionParams = matchWrap();
        sectionParams.setMargins(dp(4), dp(26), dp(4), dp(12));
        content.addView(section, sectionParams);
        section.addView(text("Heart rate zones", 16, Color.WHITE, Typeface.BOLD), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        section.addView(label("BPM", 10, 0x88FFFFFF));

        LinearLayout zones = glassPanel(22);
        zones.setOrientation(LinearLayout.VERTICAL);
        zones.setPadding(dp(16), dp(8), dp(16), dp(8));
        content.addView(zones);

        EditText z0 = addSettingRow(zones, "0", "Resting", "Below threshold", "<", zone0High, -1);
        EditText z1Low = addSettingRow(zones, "1", "Recovery", "Very light", "", zone1Low, zone2Low);
        EditText z2LowInput = addSettingRow(zones, "2", "Aerobic base", "The target zone", "", zone2Low, zone2High);
        EditText z3LowInput = addSettingRow(zones, "3", "Tempo", "Moderate", "", zone2High, zone3High);
        EditText z4LowInput = addSettingRow(zones, "4", "Threshold", "Hard", "", zone3High, zone4High);
        EditText z5 = addSettingRow(zones, "5", "Max", "Anything above", ">", zone4High, -1);

        LinearLayout fourSection = row();
        LinearLayout.LayoutParams fourSectionParams = matchWrap();
        fourSectionParams.setMargins(dp(4), dp(26), dp(4), dp(12));
        content.addView(fourSection, fourSectionParams);
        fourSection.addView(text("Norwegian 4x4", 16, Color.WHITE, Typeface.BOLD),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        fourSection.addView(label("HRMAX", 10, 0x88FFFFFF));

        LinearLayout fourSettings = glassPanel(22);
        fourSettings.setOrientation(LinearLayout.VERTICAL);
        fourSettings.setPadding(dp(16), dp(10), dp(16), dp(12));
        content.addView(fourSettings);
        EditText maxHrInput = addSimpleSettingRow(fourSettings, "Max HR", "From WHOOP", fourByFourMaxHr > 0 ? String.valueOf(fourByFourMaxHr) : "", true);
        EditText warmupInput = addSimpleSettingRow(fourSettings, "Warm-up", "1-10 minutes", String.valueOf(fourByFourWarmupMinutes), true);
        TextView preview = label(fourByFourSettingsPreview(), 12, 0xAAFFFFFF);
        LinearLayout.LayoutParams previewParams = matchWrap();
        previewParams.setMargins(0, dp(8), 0, 0);
        fourSettings.addView(preview, previewParams);

        save.setOnClickListener(view -> {
            displayName = safeName(nameInput.getText().toString());
            zone0High = parseInt(z0, zone0High);
            zone1Low = parseInt(z1Low, zone1Low);
            zone2Low = parseInt(z2LowInput, zone2Low);
            zone2High = parseHighFromRow(z2LowInput, zone2High);
            zone3High = parseHighFromRow(z3LowInput, zone3High);
            zone4High = parseHighFromRow(z4LowInput, zone4High);
            int z5Start = parseInt(z5, zone4High);
            if (z5Start > 0) {
                zone4High = z5Start;
            }
            fourByFourMaxHr = Math.max(0, parseInt(maxHrInput, fourByFourMaxHr));
            fourByFourWarmupMinutes = clamp(parseInt(warmupInput, fourByFourWarmupMinutes), 1, 10);
            normalizeZones();
            saveSettings();
            log("Settings saved. Zone 2=" + zone2Low + "-" + zone2High
                    + " bpm, 4x4 maxHR=" + fourByFourMaxHr
                    + ", warmup=" + fourByFourWarmupMinutes + " min.");
            updateNotification();
            showScreen(Screen.ME);
        });

        LinearLayout paired = glassPanel(18);
        paired.setPadding(dp(16), dp(14), dp(16), dp(14));
        LinearLayout.LayoutParams pairedParams = matchWrap();
        pairedParams.setMargins(0, dp(14), 0, 0);
        content.addView(paired, pairedParams);
        paired.addView(label("WHOOP broadcast", 13, 0x99FFFFFF), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        paired.addView(label(hasActiveConnection() ? "Paired" : "Not connected", 13, hasActiveConnection() ? COLOR_GOOD : 0x88FFFFFF));

        addWeightSpacer();
        content.addView(bottomNav(Screen.ME));
    }

    private EditText addSimpleSettingRow(LinearLayout parent, String name, String sub, String value, boolean numeric) {
        LinearLayout row = row();
        row.setPadding(0, dp(9), 0, dp(9));
        parent.addView(row, matchWrap());
        LinearLayout copy = column();
        row.addView(copy, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        copy.addView(text(name, 14, Color.WHITE, Typeface.BOLD));
        copy.addView(label(sub, 11, 0x88FFFFFF));
        EditText input = editText(value, numeric);
        row.addView(input);
        return input;
    }

    private EditText addSettingRow(LinearLayout parent, String tag, String name, String sub, String prefix, int low, int high) {
        LinearLayout row = row();
        row.setPadding(0, dp(10), 0, dp(10));
        parent.addView(row, matchWrap());
        row.addView(zoneTag(tag, colorForZoneTag(tag)));

        LinearLayout copy = column();
        LinearLayout.LayoutParams copyParams = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        copyParams.setMargins(dp(12), 0, dp(10), 0);
        row.addView(copy, copyParams);
        copy.addView(text(name, 14, Color.WHITE, Typeface.BOLD));
        copy.addView(label(sub, 11, 0x88FFFFFF));

        LinearLayout inputs = row();
        inputs.setGravity(Gravity.CENTER_VERTICAL);
        row.addView(inputs);
        if (!TextUtils.isEmpty(prefix)) {
            inputs.addView(label(prefix, 14, 0x99FFFFFF));
        }
        EditText lowBox = editText(String.valueOf(low), true);
        inputs.addView(lowBox);
        if (high > 0) {
            inputs.addView(label("-", 14, 0x88FFFFFF));
            EditText highBox = editText(String.valueOf(high), true);
            inputs.addView(highBox);
            lowBox.setTag(highBox);
        }
        return lowBox;
    }

    private int parseHighFromRow(EditText lowBox, int fallback) {
        Object tag = lowBox.getTag();
        if (tag instanceof EditText) {
            return parseInt((EditText) tag, fallback);
        }
        return fallback;
    }

    private void refreshStateViews() {
        HrState state = currentHrState();
        if (homeBpmText != null) {
            homeBpmText.setText(lastBpmText());
        }
        if (homeStateText != null) {
            homeStateText.setText(stateLabel(state));
        }
        if (gaugeView != null) {
            gaugeView.setValues(lastBpm, state, zone2Low, zone2High);
        }
        if (trainerBpmText != null) {
            trainerBpmText.setText(lastBpm > 0 ? String.valueOf(lastBpm) : "--");
            trainerBpmText.setTextColor(colorForState(state));
            trainerBpmText.setShadowLayer(dp(22), 0, 0, glowForState(state));
        }
        if (trainerStateText != null) {
            styleZonePill(trainerStateText, state);
        }
        if (trainerZonesList != null) {
            trainerZonesList.removeAllViews();
            trainerZonesList.addView(zoneDisplayRow("1", "Zone 1", "Recovery", zone1Low, zone2Low, state == HrState.BELOW));
            trainerZonesList.addView(zoneDisplayRow("2", "Zone 2", "Aerobic base - target", zone2Low, zone2High, state == HrState.IN_ZONE));
            trainerZonesList.addView(zoneDisplayRow("3", "Zone 3", "Tempo", zone2High, zone3High, state == HrState.ABOVE));
        }
        if (trainerActionButton != null) {
            trainerActionButton.setText(zone2ActionLabel());
        }
        if (fourByFourPhaseText != null) {
            fourByFourPhaseText.setText(fourByFourPhaseLabel());
        }
        if (fourByFourTimerText != null) {
            fourByFourTimerText.setText(fourByFourTimerLabel());
        }
        if (fourByFourBpmText != null) {
            fourByFourBpmText.setText(lastBpmText());
        }
        if (fourByFourTargetText != null) {
            fourByFourTargetText.setText(fourByFourTargetLabel());
        }
        if (fourByFourReadyText != null) {
            fourByFourReadyText.setText(fourByFourReadyLabel());
            fourByFourReadyText.setTextColor(fourByFourReadyColor());
        }
        if (fourByFourDirectiveText != null) {
            styleWorkoutPill(fourByFourDirectiveText, fourByFourDirective, directiveColor());
        }
        if (fourByFourActionButton != null) {
            fourByFourActionButton.setText(fourByFourActionLabel());
        }
    }

    private void onZone2ActionClicked() {
        if (activeWorkout == ActiveWorkout.ZONE2) {
            endActiveWorkout("Zone2Trainer ended");
            return;
        }
        if (!hasActiveConnection() || lastBpm <= 0) {
            log("Zone2Trainer start blocked because WHOOP is not streaming live HR.");
            showScreen(Screen.HOME);
            return;
        }
        startZone2Workout();
    }

    private void startZone2Workout() {
        if (activeWorkout == ActiveWorkout.NORWEGIAN_4X4) {
            endFourByFourWorkout(false, "Zone2Trainer started");
        }
        activeWorkout = ActiveWorkout.ZONE2;
        lastHrState = HrState.UNKNOWN;
        saveActiveWorkoutState();
        log("Zone2Trainer active.");
        startTrainingForegroundService("Zone2Trainer started");
        refreshVisible();
    }

    private String zone2ActionLabel() {
        if (activeWorkout == ActiveWorkout.ZONE2) {
            return "End Zone2Trainer";
        }
        if (!hasActiveConnection() || lastBpm <= 0) {
            return "Connect WHOOP from Home";
        }
        return "Start Zone2Trainer";
    }

    private void onFourByFourActionClicked() {
        if (activeWorkout == ActiveWorkout.NORWEGIAN_4X4) {
            endFourByFourWorkout(false, "Norwegian 4x4 ended");
            return;
        }
        if (!hasActiveConnection() || lastBpm <= 0) {
            log("Norwegian 4x4 start blocked because WHOOP is not streaming live HR.");
            showScreen(Screen.HOME);
            return;
        }
        if (fourByFourMaxHr <= 0) {
            log("Norwegian 4x4 start blocked because max HR is not set.");
            showScreen(Screen.ME);
            return;
        }
        startFourByFourWorkout();
    }

    private void startFourByFourWorkout() {
        if (activeWorkout == ActiveWorkout.ZONE2) {
            activeWorkout = ActiveWorkout.NONE;
        }
        activeWorkout = ActiveWorkout.NORWEGIAN_4X4;
        fourByFourPhase = FourByFourPhase.WARMUP;
        fourByFourIntervalIndex = 0;
        fourByFourPhaseStartedAt = System.currentTimeMillis();
        fourByFourDirective = "Warm-up";
        resetFourByFourCueState();
        saveActiveWorkoutState();
        playFourByFourCue("Warm-up started", warmupStartCue(), true);
        startWorkoutTicker();
        startTrainingForegroundService("Norwegian 4x4 started");
        log("Norwegian 4x4 active. warmup=" + fourByFourWarmupMinutes
                + " min, maxHR=" + fourByFourMaxHr + ".");
        refreshVisible();
    }

    private void endActiveWorkout(String reason) {
        if (activeWorkout == ActiveWorkout.NORWEGIAN_4X4) {
            endFourByFourWorkout(false, reason);
            return;
        }
        if (activeWorkout == ActiveWorkout.ZONE2) {
            activeWorkout = ActiveWorkout.NONE;
            lastHrState = HrState.UNKNOWN;
            saveActiveWorkoutState();
            log(reason + ".");
            updateNotification();
            refreshVisible();
        }
    }

    private void endFourByFourWorkout(boolean completed, String reason) {
        clearPendingAudioCue();
        if (completed) {
            playFourByFourCue("Workout complete", R.raw.workout_complete, true);
        }
        activeWorkout = ActiveWorkout.NONE;
        fourByFourDirective = completed ? "Complete" : "Ready";
        mainHandler.removeCallbacks(workoutTickRunnable);
        saveActiveWorkoutState();
        log(reason + ".");
        updateNotification();
        refreshVisible();
    }

    private void startWorkoutTicker() {
        mainHandler.removeCallbacks(workoutTickRunnable);
        if (activeWorkout == ActiveWorkout.NORWEGIAN_4X4) {
            mainHandler.post(workoutTickRunnable);
        }
    }

    private void tickFourByFourWorkout() {
        long now = System.currentTimeMillis();
        long elapsed = Math.max(0, now - fourByFourPhaseStartedAt);
        long duration = fourByFourPhaseDuration();
        if (elapsed >= duration) {
            advanceFourByFourPhase();
        } else {
            evaluateFourByFourTimeCues(duration - elapsed, duration);
            evaluateFourByFourHeartRate(elapsed, duration);
            refreshStateViews();
            startTrainingForegroundService("Norwegian 4x4 tick");
        }
    }

    private void advanceFourByFourPhase() {
        if (fourByFourPhase == FourByFourPhase.WARMUP) {
            enterFourByFourPhase(FourByFourPhase.INTERVAL, 1);
            return;
        }
        if (fourByFourPhase == FourByFourPhase.INTERVAL) {
            if (fourByFourIntervalIndex >= 4) {
                enterFourByFourPhase(FourByFourPhase.COOLDOWN, 4);
            } else {
                enterFourByFourPhase(FourByFourPhase.RECOVERY, fourByFourIntervalIndex);
            }
            return;
        }
        if (fourByFourPhase == FourByFourPhase.RECOVERY) {
            enterFourByFourPhase(FourByFourPhase.INTERVAL, fourByFourIntervalIndex + 1);
            return;
        }
        endFourByFourWorkout(true, "Norwegian 4x4 complete");
    }

    private void enterFourByFourPhase(FourByFourPhase phase, int intervalIndex) {
        fourByFourPhase = phase;
        fourByFourIntervalIndex = intervalIndex;
        fourByFourPhaseStartedAt = System.currentTimeMillis();
        resetFourByFourCueState();
        clearPendingAudioCue();
        fourByFourDirective = fourByFourPhaseLabel();
        saveActiveWorkoutState();
        if (phase == FourByFourPhase.INTERVAL) {
            playFourByFourCue("Interval " + intervalIndex + " started", intervalStartCue(intervalIndex), true);
        } else if (phase == FourByFourPhase.RECOVERY) {
            playFourByFourCue("Recovery " + intervalIndex + " started", recoveryStartCue(intervalIndex), true);
        } else if (phase == FourByFourPhase.COOLDOWN) {
            playFourByFourCue("Cooldown started", R.raw.cooldown_started_easy_running, true);
        }
        refreshStateViews();
        startTrainingForegroundService("Norwegian 4x4 phase changed");
    }

    private void evaluateFourByFourTimeCues(long remaining, long duration) {
        if (fourByFourPhase == FourByFourPhase.WARMUP) {
            if (duration > 5 * ONE_MINUTE_MS) {
                cueAtRemaining("warmup_5m", remaining, 5 * ONE_MINUTE_MS, R.raw.warmup_5_min_left);
            }
            if (duration > 2 * ONE_MINUTE_MS) {
                cueAtRemaining("warmup_2m", remaining, 2 * ONE_MINUTE_MS, R.raw.warmup_2_min_left);
            }
            if (duration > ONE_MINUTE_MS) {
                cueAtRemaining("warmup_1m", remaining, ONE_MINUTE_MS, R.raw.warmup_1_min_to_first_interval);
            }
        } else if (fourByFourPhase == FourByFourPhase.INTERVAL) {
            cueAtRemaining("interval_2m", remaining, 2 * ONE_MINUTE_MS, R.raw.interval_2_min_left_target_now);
            cueAtRemaining("interval_1m", remaining, ONE_MINUTE_MS, R.raw.interval_1_min_left);
        } else if (fourByFourPhase == FourByFourPhase.RECOVERY) {
            cueAtRemaining("recovery_1m", remaining, ONE_MINUTE_MS, R.raw.recovery_1_min_left);
        }
        cueAtRemaining("thirty_seconds", remaining, 30_000, R.raw.thirty_seconds);
        cueCountdown(remaining);
    }

    private void evaluateFourByFourHeartRate(long elapsed, long duration) {
        if (lastBpm <= 0 || fourByFourMaxHr <= 0) {
            return;
        }
        if (duration - elapsed <= 10_000) {
            return;
        }
        if (System.currentTimeMillis() - lastFourByFourPhaseCueAt < AUDIO_CUE_LOCK_MS) {
            return;
        }
        int p50 = hrPercent(50);
        int p60 = hrPercent(60);
        int p70 = hrPercent(70);
        int p80 = hrPercent(80);
        int p85 = hrPercent(85);
        int p90 = hrPercent(90);
        int p95 = hrPercent(95);

        if (fourByFourPhase == FourByFourPhase.WARMUP) {
            if (lastBpm > p80) {
                playFourByFourHrCue("warmup_too_hard", "Too hard for warm-up", R.raw.warmup_too_hard_slow_down, true);
            } else if (duration - elapsed <= 90_000 && lastBpm < p60) {
                playFourByFourHrCue("warmup_build", "Start building gently", R.raw.warmup_90_sec_build_gently, false);
            } else if (duration - elapsed <= 90_000 && lastBpm <= p70) {
                playFourByFourHrCue("warmup_good", "Good. Stay relaxed", R.raw.warmup_good_stay_relaxed, false);
            }
        } else if (fourByFourPhase == FourByFourPhase.INTERVAL) {
            if (lastBpm >= p95) {
                playFourByFourHrCue("interval_slow", "Slow it down a bit", R.raw.interval_slow_down_bit, true);
            } else if (lastBpm >= p90) {
                playFourByFourHrCue("interval_hold", "Hold this effort", R.raw.interval_hold_effort, true);
            } else if (lastBpm >= p85) {
                playFourByFourHrCue("interval_build", "Good. Keep building", R.raw.interval_good_keep_building, false);
            } else if (elapsed >= 2 * ONE_MINUTE_MS) {
                playFourByFourHrCue("interval_increase", "Increase effort", R.raw.interval_increase_effort, true);
            }
        } else if (fourByFourPhase == FourByFourPhase.RECOVERY && elapsed >= 45_000) {
            if (lastBpm > p70) {
                playFourByFourHrCue("recovery_slow", "Slow to recover", R.raw.recovery_slow_to_recover, true);
            } else if (lastBpm < p50) {
                playFourByFourHrCue("recovery_too_much", "Stay moving", R.raw.recovery_too_much_stay_moving, false);
            }
        }
    }

    private void cueAtRemaining(String key, long remaining, long threshold, int rawResourceId) {
        if (remaining <= threshold) {
            playFourByFourCueOnce(key, "Time cue " + key, rawResourceId);
        }
    }

    private void cueCountdown(long remaining) {
        int seconds = (int) Math.ceil(remaining / 1000.0);
        if (seconds == 5) playFourByFourCountdownCueOnce("countdown_5", "Countdown 5", R.raw.countdown_5);
        if (seconds == 4) playFourByFourCountdownCueOnce("countdown_4", "Countdown 4", R.raw.countdown_4);
        if (seconds == 3) playFourByFourCountdownCueOnce("countdown_3", "Countdown 3", R.raw.countdown_3);
        if (seconds == 2) playFourByFourCountdownCueOnce("countdown_2", "Countdown 2", R.raw.countdown_2);
        if (seconds == 1) playFourByFourCountdownCueOnce("countdown_1", "Countdown 1", R.raw.countdown_1);
    }

    private void playFourByFourCueOnce(String key, String reason, int rawResourceId) {
        if (fourByFourPlayedCues.add(key)) {
            playFourByFourCue(reason, rawResourceId, true);
        }
    }

    private void playFourByFourCountdownCueOnce(String key, String reason, int rawResourceId) {
        if (fourByFourPlayedCues.add(key)) {
            playImmediateAudioCue("Norwegian 4x4: " + reason, rawResourceId);
        }
    }

    private void playFourByFourHrCue(String key, String directive, int rawResourceId, boolean urgent) {
        fourByFourDirective = directive;
        if (key.equals(lastFourByFourHrBand)) {
            return;
        }
        long now = System.currentTimeMillis();
        if (!urgent && now - lastFourByFourHrCueAt < ALERT_COOLDOWN_MS) {
            refreshStateViews();
            return;
        }
        lastFourByFourHrBand = key;
        lastFourByFourHrCueAt = System.currentTimeMillis();
        playFourByFourCue(directive, rawResourceId, false);
        refreshStateViews();
    }

    private void playFourByFourCue(String reason, int rawResourceId, boolean phaseCue) {
        if (phaseCue) {
            lastFourByFourPhaseCueAt = System.currentTimeMillis();
        }
        playAudioCue("Norwegian 4x4: " + reason, rawResourceId);
    }

    private void resetFourByFourCueState() {
        fourByFourPlayedCues.clear();
        lastFourByFourHrCueAt = 0;
        lastFourByFourPhaseCueAt = System.currentTimeMillis();
        lastFourByFourHrBand = "";
    }

    private long fourByFourPhaseDuration() {
        if (fourByFourPhase == FourByFourPhase.WARMUP) {
            return fourByFourWarmupMinutes * ONE_MINUTE_MS;
        }
        if (fourByFourPhase == FourByFourPhase.INTERVAL) {
            return FOUR_BY_FOUR_INTERVAL_MS;
        }
        if (fourByFourPhase == FourByFourPhase.RECOVERY) {
            return FOUR_BY_FOUR_RECOVERY_MS;
        }
        return FOUR_BY_FOUR_COOLDOWN_MS;
    }

    private int intervalStartCue(int intervalIndex) {
        if (intervalIndex == 2) return R.raw.interval_2_start_build_now;
        if (intervalIndex == 3) return R.raw.interval_3_start_build_now;
        if (intervalIndex == 4) return R.raw.interval_4_start_build_now;
        return R.raw.interval_1_start_build_now;
    }

    private int recoveryStartCue(int intervalIndex) {
        if (intervalIndex == 2) return R.raw.recovery_2_start_3_min_easy;
        if (intervalIndex == 3) return R.raw.recovery_3_start_3_min_easy;
        return R.raw.recovery_1_start_3_min_easy;
    }

    private int warmupStartCue() {
        if (fourByFourWarmupMinutes == 5) return R.raw.warmup_started_5_min_easy;
        if (fourByFourWarmupMinutes == 6) return R.raw.warmup_started_6_min_easy;
        if (fourByFourWarmupMinutes == 7) return R.raw.warmup_started_7_min_easy;
        if (fourByFourWarmupMinutes == 8) return R.raw.warmup_started_8_min_easy;
        if (fourByFourWarmupMinutes == 9) return R.raw.warmup_started_9_min_easy;
        return R.raw.warmup_started_10_min_easy;
    }

    private void onConnectClicked() {
        if (scanning) {
            manualDisconnect = true;
            reconnecting = false;
            mainHandler.removeCallbacks(reconnectRunnable);
            stopScan();
            status = "Scan stopped";
            updateNotification();
            stopTrainingForegroundService("Scan stopped manually");
            refreshVisible();
            return;
        }

        if (hasActiveConnection()) {
            status = streaming ? "Streaming" : "Connected";
            log("Connect ignored because an active GATT connection already exists.");
            refreshVisible();
            updateNotification();
            return;
        }

        closeGatt();
        seenDeviceKeys.clear();

        if (bluetoothAdapter == null) {
            log("Bluetooth adapter is not available on this device.");
            status = "Bluetooth unavailable";
            refreshVisible();
            return;
        }

        if (!hasRequiredPermissions()) {
            requestRequiredPermissions();
            return;
        }

        if (!bluetoothAdapter.isEnabled()) {
            log("Bluetooth is disabled. Asking Android to enable it.");
            Intent enableBtIntent = new Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE);
            try {
                startActivityForResult(enableBtIntent, REQUEST_ENABLE_BLUETOOTH);
            } catch (SecurityException error) {
                log("Could not request Bluetooth enable: " + error.getMessage());
            }
            return;
        }

        startScan();
    }

    private void onHomeConnectClicked() {
        if (hasActiveConnection()) {
            manualDisconnect = true;
            reconnecting = false;
            mainHandler.removeCallbacks(reconnectRunnable);
            stopScan();
            closeGatt();
            streaming = false;
            status = "Disconnected";
            endActiveWorkout("WHOOP disconnected");
            updateNotification();
            stopTrainingForegroundService("Disconnected from Home");
            refreshVisible();
        } else {
            onConnectClicked();
        }
    }

    private String homeConnectTitle() {
        if (hasActiveConnection()) {
            return "WHOOP connected";
        }
        if (reconnecting) {
            return "Reconnecting WHOOP";
        }
        if (scanning) {
            return "Scanning for WHOOP";
        }
        return "Connect to WHOOP";
    }

    private String homeConnectSubtitle() {
        if (hasActiveConnection()) {
            return deviceName;
        }
        if (reconnecting) {
            return "Trying again after link loss";
        }
        if (scanning) {
            return "Tap to stop scanning";
        }
        return "Enable HR Broadcast, then tap here";
    }

    private boolean hasRequiredPermissions() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            return checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN) == PackageManager.PERMISSION_GRANTED
                    && checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED;
        }
        return checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED;
    }

    private void requestRequiredPermissions() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            log("Requesting Android Nearby Devices permissions.");
            requestPermissions(new String[]{
                    Manifest.permission.BLUETOOTH_SCAN,
                    Manifest.permission.BLUETOOTH_CONNECT
            }, REQUEST_BLUETOOTH_PERMISSIONS);
        } else {
            log("Requesting Location permission required for BLE scans on older Android versions.");
            requestPermissions(new String[]{
                    Manifest.permission.ACCESS_FINE_LOCATION
            }, REQUEST_BLUETOOTH_PERMISSIONS);
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQUEST_BLUETOOTH_PERMISSIONS) {
            if (hasRequiredPermissions()) {
                log("Bluetooth permissions granted.");
                onConnectClicked();
            } else {
                log("Bluetooth permissions were denied. Open Settings if needed: " + Settings.ACTION_APPLICATION_DETAILS_SETTINGS);
                status = "Permission needed";
                refreshVisible();
            }
        } else if (requestCode == REQUEST_NOTIFICATION_PERMISSION) {
            log("Notification permission result received.");
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQUEST_ENABLE_BLUETOOTH) {
            log("Returned from Bluetooth enable prompt. Result=" + resultCode);
            onConnectClicked();
        }
    }

    private void startScan() {
        scanner = bluetoothAdapter.getBluetoothLeScanner();
        if (scanner == null) {
            log("BluetoothLeScanner is unavailable. Is Bluetooth fully enabled?");
            status = "Scanner unavailable";
            reconnecting = false;
            refreshVisible();
            return;
        }

        try {
            scanning = true;
            streaming = false;
            reconnecting = false;
            manualDisconnect = false;
            status = "Scanning";
            startTrainingForegroundService("BLE scan started");
            scanner.startScan(scanCallback);
            updateNotification();
            refreshVisible();
            log("BLE scan started. Auto-connect triggers on service 180D or a device name containing WHOOP.");
        } catch (SecurityException error) {
            scanning = false;
            status = "Scan permission error";
            log("Scan failed because of missing permission: " + error.getMessage());
            refreshVisible();
        }
    }

    private void stopScan() {
        if (!scanning || scanner == null) {
            return;
        }

        try {
            scanner.stopScan(scanCallback);
            log("BLE scan stopped.");
        } catch (SecurityException error) {
            log("Could not stop scan: " + error.getMessage());
        } finally {
            scanning = false;
        }
    }

    private final ScanCallback scanCallback = new ScanCallback() {
        @Override
        public void onScanResult(int callbackType, ScanResult result) {
            handleScanResult(result);
        }

        @Override
        public void onBatchScanResults(List<ScanResult> results) {
            for (ScanResult result : results) {
                handleScanResult(result);
            }
        }

        @Override
        public void onScanFailed(int errorCode) {
            scanning = false;
            status = "Scan failed";
            refreshVisible();
            log("BLE scan failed with error code " + errorCode + ".");
        }
    };

    private void handleScanResult(ScanResult result) {
        if (!scanning || bluetoothGatt != null || result == null || result.getDevice() == null) {
            return;
        }

        BluetoothDevice device = result.getDevice();
        String name = result.getScanRecord() == null ? null : result.getScanRecord().getDeviceName();
        List<ParcelUuid> serviceUuids = result.getScanRecord() == null
                ? null
                : result.getScanRecord().getServiceUuids();

        String address = safeDeviceAddress(device);
        String key = TextUtils.isEmpty(address) ? String.valueOf(result.hashCode()) : address;
        boolean hasHeartRateService = containsService(serviceUuids, HEART_RATE_SERVICE_UUID);
        boolean nameLooksLikeWhoop = name != null && name.toUpperCase(Locale.US).contains("WHOOP");

        if (seenDeviceKeys.add(key)) {
            log("Seen device: name=" + valueOrUnknown(name)
                    + ", address=" + valueOrUnknown(address)
                    + ", rssi=" + result.getRssi()
                    + ", services=" + serviceUuids);
        }

        if (hasHeartRateService || nameLooksLikeWhoop) {
            deviceName = valueOrUnknown(name);
            log("Candidate device found. name=" + deviceName
                    + ", hasHeartRateService=" + hasHeartRateService
                    + ". Connecting...");
            connectToDevice(device, name, address);
        }
    }

    private boolean containsService(List<ParcelUuid> serviceUuids, UUID target) {
        if (serviceUuids == null) {
            return false;
        }
        for (ParcelUuid serviceUuid : serviceUuids) {
            if (target.equals(serviceUuid.getUuid())) {
                return true;
            }
        }
        return false;
    }

    private String safeDeviceAddress(BluetoothDevice device) {
        try {
            return device.getAddress();
        } catch (SecurityException error) {
            return null;
        }
    }

    private void connectToDevice(BluetoothDevice device, String advertisedName, String address) {
        if (bluetoothGatt != null) {
            log("Ignoring connect request because GATT is already active.");
            return;
        }
        stopScan();
        manualDisconnect = false;
        reconnecting = false;
        status = "Connecting";
        startTrainingForegroundService("Connecting to WHOOP");
        refreshVisible();
        log("Connecting to " + valueOrUnknown(advertisedName) + " (" + valueOrUnknown(address) + ")");

        try {
            bluetoothGatt = device.connectGatt(this, false, gattCallback, BluetoothDevice.TRANSPORT_LE);
        } catch (SecurityException error) {
            log("Connect failed because of missing permission: " + error.getMessage());
            status = "Connect permission error";
            refreshVisible();
        }
    }

    private final BluetoothGattCallback gattCallback = new BluetoothGattCallback() {
        @Override
        public void onConnectionStateChange(BluetoothGatt gatt, int statusCode, int newState) {
            if (ignoreStaleGatt(gatt, "connection state")) {
                return;
            }
            log("GATT connection state changed. status=" + statusCode + ", newState=" + stateName(newState));

            if (newState == BluetoothProfile.STATE_CONNECTED) {
                status = "Connected";
                streaming = false;
                refreshVisible();
                try {
                    boolean started = gatt.discoverServices();
                    log("Service discovery started=" + started);
                } catch (SecurityException error) {
                    log("Service discovery failed: " + error.getMessage());
                }
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                boolean shouldReconnect = !manualDisconnect;
                status = shouldReconnect ? "Reconnecting" : "Disconnected";
                streaming = false;
                closeGatt();
                if (shouldReconnect) {
                    scheduleReconnect(statusCode);
                } else {
                    updateNotification();
                    refreshVisible();
                }
            }
        }

        @Override
        public void onServicesDiscovered(BluetoothGatt gatt, int statusCode) {
            if (ignoreStaleGatt(gatt, "services discovered")) {
                return;
            }
            log("Services discovered. status=" + statusCode);
            if (statusCode != BluetoothGatt.GATT_SUCCESS) {
                status = "Service discovery failed";
                refreshVisible();
                return;
            }

            BluetoothGattService heartRateService = gatt.getService(HEART_RATE_SERVICE_UUID);
            if (heartRateService == null) {
                log("Heart Rate service 180D not found after connect.");
                status = "No HR service";
                refreshVisible();
                return;
            }

            BluetoothGattCharacteristic measurement =
                    heartRateService.getCharacteristic(HEART_RATE_MEASUREMENT_UUID);
            if (measurement == null) {
                log("Heart Rate Measurement characteristic 2A37 not found.");
                status = "No HR measurement";
                refreshVisible();
                return;
            }

            enableHeartRateNotifications(gatt, measurement);
        }

        @Override
        public void onDescriptorWrite(BluetoothGatt gatt, BluetoothGattDescriptor descriptor, int statusCode) {
            if (ignoreStaleGatt(gatt, "descriptor write")) {
                return;
            }
            log("Descriptor write complete. uuid=" + descriptor.getUuid() + ", status=" + statusCode);
            if (CLIENT_CHARACTERISTIC_CONFIG_UUID.equals(descriptor.getUuid())
                    && statusCode == BluetoothGatt.GATT_SUCCESS) {
                status = "Streaming";
                streaming = true;
                startTrainingForegroundService("GATT descriptor subscribed");
                updateNotification();
                refreshVisible();
            }
        }

        @Override
        public void onCharacteristicChanged(
                BluetoothGatt gatt,
                BluetoothGattCharacteristic characteristic,
                byte[] value
        ) {
            handleCharacteristicChanged(gatt, characteristic, value);
        }

        @Override
        public void onCharacteristicChanged(BluetoothGatt gatt, BluetoothGattCharacteristic characteristic) {
            handleCharacteristicChanged(gatt, characteristic, characteristic.getValue());
        }
    };

    private void enableHeartRateNotifications(
            BluetoothGatt gatt,
            BluetoothGattCharacteristic measurement
    ) {
        try {
            boolean notificationSet = gatt.setCharacteristicNotification(measurement, true);
            log("setCharacteristicNotification returned " + notificationSet);
        } catch (SecurityException error) {
            log("Could not enable local characteristic notifications: " + error.getMessage());
            status = "Notification permission error";
            refreshVisible();
            return;
        }

        BluetoothGattDescriptor cccd = measurement.getDescriptor(CLIENT_CHARACTERISTIC_CONFIG_UUID);
        if (cccd == null) {
            log("CCCD descriptor 2902 not found; cannot subscribe.");
            status = "No notification descriptor";
            refreshVisible();
            return;
        }

        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                int result = gatt.writeDescriptor(
                        cccd,
                        BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE);
                log("writeDescriptor returned status code " + result
                        + " (SUCCESS=" + BluetoothStatusCodes.SUCCESS + ").");
            } else {
                cccd.setValue(BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE);
                boolean queued = gatt.writeDescriptor(cccd);
                log("writeDescriptor queued=" + queued);
            }
        } catch (SecurityException error) {
            log("Could not write CCCD descriptor: " + error.getMessage());
            status = "Subscribe permission error";
            refreshVisible();
        }
    }

    private void handleCharacteristicChanged(
            BluetoothGatt sourceGatt,
            BluetoothGattCharacteristic characteristic,
            byte[] value
    ) {
        if (ignoreStaleGatt(sourceGatt, "heart rate notification")) {
            return;
        }
        if (!HEART_RATE_MEASUREMENT_UUID.equals(characteristic.getUuid())) {
            log("Ignoring notification from " + characteristic.getUuid());
            return;
        }

        Integer bpm = parseHeartRate(value);
        if (bpm == null) {
            log("Received malformed HR packet: " + bytesToHex(value));
            return;
        }

        boolean firstLiveHeartRate = lastBpm <= 0 || !streaming;
        lastBpm = bpm;
        streaming = true;
        status = "Streaming";
        log("Heart rate notification: " + bpm + " bpm, raw=" + bytesToHex(value));
        maybeUpdateTrainingForegroundService("Heart rate tick");
        mainHandler.post(() -> {
            if (firstLiveHeartRate) {
                refreshVisible();
            } else {
                refreshStateViews();
            }
            updateNotification();
        });
        evaluateHeartRateAlert(bpm);
    }

    private void evaluateHeartRateAlert(int bpm) {
        if (activeWorkout != ActiveWorkout.ZONE2) {
            return;
        }
        HrState state = currentHrStateForBpm(bpm);
        HrState previous = lastHrState;
        if (state == HrState.IN_ZONE) {
            if (previous == HrState.BELOW || previous == HrState.ABOVE) {
                log("Heart rate returned to Zone 2: " + bpm + " bpm.");
                playAudioCue("Heart rate returned to Zone 2: " + bpm + " bpm", R.raw.correct);
            }
            lastHrState = state;
            return;
        }

        long now = System.currentTimeMillis();
        boolean stateChanged = state != lastHrState;
        boolean cooldownExpired = now - lastOutOfZoneAlertAt >= ALERT_COOLDOWN_MS;
        lastHrState = state;

        if (!stateChanged && !cooldownExpired) {
            log("Alert skipped by cooldown. state=" + state + ", bpm=" + bpm + ".");
            return;
        }

        lastOutOfZoneAlertAt = now;
        if (state == HrState.BELOW) {
            playAudioCue("Heart rate below Zone 2: " + bpm + " bpm", R.raw.faster);
        } else if (state == HrState.ABOVE) {
            playAudioCue("Heart rate above Zone 2: " + bpm + " bpm", R.raw.slow);
        }
    }

    private void playAudioCue(String reason, int rawResourceId) {
        mainHandler.post(() -> startAudioCue(reason, rawResourceId));
    }

    private void playImmediateAudioCue(String reason, int rawResourceId) {
        mainHandler.post(() -> {
            log("Playing immediate audio cue: " + reason + ".");
            int soundId = soundIdForResource(rawResourceId);
            if (soundPool == null || soundId == 0) {
                log("Immediate audio cue could not start because SoundPool is not ready.");
                return;
            }
            if (loadedSoundTarget > 0 && loadedSoundCount < loadedSoundTarget) {
                log("Immediate audio cue skipped because MP3 resources are still loading.");
                return;
            }
            int focusResult = requestCueAudioFocus(reason);
            int streamId = soundPool.play(soundId, 1.0f, 1.0f, 2, 0, 1.0f);
            if (streamId == 0) {
                log("Immediate SoundPool play returned 0; cue did not start.");
                return;
            }
            log("Immediate SoundPool stream started. streamId=" + streamId
                    + ", focusResult=" + audioFocusRequestResultName(focusResult)
                    + ", cue=" + cueName(rawResourceId)
                    + ", interactive=" + isDeviceInteractive() + ".");
            mainHandler.postDelayed(this::abandonCueAudioFocus, 650);
        });
    }

    private void startAudioCue(String reason, int rawResourceId) {
        if (alertInProgress) {
            pendingAudioCueReason = reason;
            pendingAudioCueResourceId = rawResourceId;
            log("Alert already in progress; queued latest cue. reason=" + reason);
            return;
        }

        alertInProgress = true;
        log("Playing audio cue: " + reason + ".");

        int soundId = soundIdForResource(rawResourceId);
        if (soundPool == null || soundId == 0) {
            finishAudioCue("Audio cue could not start because SoundPool is not ready.");
            return;
        }

        if (loadedSoundTarget > 0 && loadedSoundCount < loadedSoundTarget) {
            finishAudioCue("Audio cue skipped because MP3 resources are still loading.");
            return;
        }

        int focusResult = requestCueAudioFocus(reason);
        int streamId = soundPool.play(soundId, 1.0f, 1.0f, 1, 0, 1.0f);
        if (streamId == 0) {
            finishAudioCue("SoundPool play returned 0; cue did not start.");
            return;
        }

        log("SoundPool stream started. streamId=" + streamId
                + ", focusResult=" + audioFocusRequestResultName(focusResult)
                + ", cue=" + cueName(rawResourceId)
                + ", interactive=" + isDeviceInteractive() + ".");
        mainHandler.postDelayed(
                () -> finishAudioCue("Audio cue lock released."),
                AUDIO_CUE_LOCK_MS);
    }

    private void setupSoundPool() {
        audioManager = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
        AudioAttributes audioAttributes = new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            audioFocusRequest = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                    .setAudioAttributes(audioAttributes)
                    .setAcceptsDelayedFocusGain(false)
                    .setWillPauseWhenDucked(false)
                    .setOnAudioFocusChangeListener(audioFocusChangeListener)
                    .build();
        }
        soundPool = new SoundPool.Builder()
                .setMaxStreams(2)
                .setAudioAttributes(audioAttributes)
                .build();
        soundPool.setOnLoadCompleteListener((pool, sampleId, statusCode) -> {
            if (statusCode == 0) {
                loadedSoundCount++;
                log("Audio cue loaded. sampleId=" + sampleId
                        + ", loaded=" + loadedSoundCount + "/" + loadedSoundTarget + ".");
            } else {
                log("Audio cue failed to load. sampleId=" + sampleId + ", status=" + statusCode + ".");
            }
        });
        slowSoundId = loadCue(R.raw.slow);
        fasterSoundId = loadCue(R.raw.faster);
        correctSoundId = loadCue(R.raw.correct);
        loadCue(R.raw.cooldown_started_easy_running);
        loadCue(R.raw.countdown_1);
        loadCue(R.raw.countdown_2);
        loadCue(R.raw.countdown_3);
        loadCue(R.raw.countdown_4);
        loadCue(R.raw.countdown_5);
        loadCue(R.raw.interval_1_min_left);
        loadCue(R.raw.interval_1_start_build_now);
        loadCue(R.raw.interval_2_min_left_target_now);
        loadCue(R.raw.interval_2_start_build_now);
        loadCue(R.raw.interval_3_start_build_now);
        loadCue(R.raw.interval_4_start_build_now);
        loadCue(R.raw.interval_good_keep_building);
        loadCue(R.raw.interval_hold_effort);
        loadCue(R.raw.interval_increase_effort);
        loadCue(R.raw.interval_slow_down_bit);
        loadCue(R.raw.recovery_1_min_left);
        loadCue(R.raw.recovery_1_start_3_min_easy);
        loadCue(R.raw.recovery_2_start_3_min_easy);
        loadCue(R.raw.recovery_3_start_3_min_easy);
        loadCue(R.raw.recovery_slow_to_recover);
        loadCue(R.raw.recovery_too_much_stay_moving);
        loadCue(R.raw.thirty_seconds);
        loadCue(R.raw.warmup_1_min_to_first_interval);
        loadCue(R.raw.warmup_2_min_left);
        loadCue(R.raw.warmup_5_min_left);
        loadCue(R.raw.warmup_90_sec_build_gently);
        loadCue(R.raw.warmup_good_stay_relaxed);
        loadCue(R.raw.warmup_started_5_min_easy);
        loadCue(R.raw.warmup_started_6_min_easy);
        loadCue(R.raw.warmup_started_7_min_easy);
        loadCue(R.raw.warmup_started_8_min_easy);
        loadCue(R.raw.warmup_started_9_min_easy);
        loadCue(R.raw.warmup_started_10_min_easy);
        loadCue(R.raw.warmup_too_hard_slow_down);
        loadCue(R.raw.workout_complete);
        log("SoundPool loading MP3 cues. slow=" + slowSoundId
                + ", faster=" + fasterSoundId + ", correct=" + correctSoundId + ".");
    }

    private int loadCue(int rawResourceId) {
        int soundId = soundPool.load(this, rawResourceId, 1);
        soundIds.put(rawResourceId, soundId);
        loadedSoundTarget++;
        return soundId;
    }

    private int requestCueAudioFocus(String reason) {
        if (audioManager == null) {
            log("Audio focus skipped because AudioManager is unavailable. reason=" + reason + ".");
            return AudioManager.AUDIOFOCUS_REQUEST_FAILED;
        }
        int result;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && audioFocusRequest != null) {
            result = audioManager.requestAudioFocus(audioFocusRequest);
        } else {
            result = audioManager.requestAudioFocus(
                    audioFocusChangeListener,
                    AudioManager.STREAM_MUSIC,
                    AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK);
        }
        log("Audio focus requested for cue. result=" + audioFocusRequestResultName(result)
                + ", reason=" + reason
                + ", foregroundServiceExpected=" + (scanning || streaming || reconnecting || hasActiveConnection())
                + ", interactive=" + isDeviceInteractive() + ".");
        if (result != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
            log("Audio focus was not granted; playing cue anyway without guaranteed ducking. result="
                    + audioFocusRequestResultName(result) + ".");
        }
        return result;
    }

    private void abandonCueAudioFocus() {
        if (audioManager == null) {
            return;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && audioFocusRequest != null) {
            audioManager.abandonAudioFocusRequest(audioFocusRequest);
        } else {
            audioManager.abandonAudioFocus(audioFocusChangeListener);
        }
        log("Audio focus abandoned after cue.");
    }

    private int soundIdForResource(int rawResourceId) {
        Integer soundId = soundIds.get(rawResourceId);
        return soundId == null ? 0 : soundId;
    }

    private void finishAudioCue(String message) {
        alertInProgress = false;
        abandonCueAudioFocus();
        log(message);
        if (pendingAudioCueReason != null && pendingAudioCueResourceId != 0) {
            String queuedReason = pendingAudioCueReason;
            int queuedResourceId = pendingAudioCueResourceId;
            pendingAudioCueReason = null;
            pendingAudioCueResourceId = 0;
            log("Playing queued audio cue next: " + queuedReason + ".");
            mainHandler.postDelayed(() -> startAudioCue(queuedReason, queuedResourceId), 120);
        }
    }

    private void clearPendingAudioCue() {
        pendingAudioCueReason = null;
        pendingAudioCueResourceId = 0;
    }

    private void releaseAudio() {
        if (soundPool != null) {
            soundPool.release();
            soundPool = null;
        }
        abandonCueAudioFocus();
        alertInProgress = false;
        pendingAudioCueReason = null;
        pendingAudioCueResourceId = 0;
    }

    private Integer parseHeartRate(byte[] value) {
        if (value == null || value.length < 2) {
            return null;
        }

        int flags = value[0] & 0xFF;
        boolean isUint16 = (flags & 0x01) == 0x01;
        if (isUint16) {
            if (value.length < 3) {
                return null;
            }
            return (value[1] & 0xFF) | ((value[2] & 0xFF) << 8);
        }

        return value[1] & 0xFF;
    }

    private void closeGatt() {
        if (bluetoothGatt == null) {
            return;
        }

        try {
            bluetoothGatt.disconnect();
            bluetoothGatt.close();
            log("GATT closed.");
        } catch (SecurityException error) {
            log("Could not close GATT cleanly: " + error.getMessage());
        } finally {
            bluetoothGatt = null;
            streaming = false;
        }
    }

    private void scheduleReconnect(int statusCode) {
        if (manualDisconnect) {
            reconnecting = false;
            return;
        }
        reconnecting = true;
        status = "Reconnecting";
        log("Unexpected GATT disconnect. status=" + statusCode + ". Scheduling reconnect scan.");
        startTrainingForegroundService("Unexpected GATT disconnect");
        updateNotification();
        refreshVisible();
        mainHandler.removeCallbacks(reconnectRunnable);
        mainHandler.postDelayed(reconnectRunnable, 1_500);
    }

    private void startTrainingForegroundService(String reason) {
        Intent intent = new Intent(this, ZoneTrainingForegroundService.class);
        intent.setAction(ZoneTrainingForegroundService.ACTION_START_OR_UPDATE);
        intent.putExtra(ZoneTrainingForegroundService.EXTRA_STATUS, statusForService(reason));
        intent.putExtra(ZoneTrainingForegroundService.EXTRA_BPM, lastBpm);
        intent.putExtra(ZoneTrainingForegroundService.EXTRA_TITLE, serviceNotificationTitle());
        intent.putExtra(ZoneTrainingForegroundService.EXTRA_TEXT, serviceNotificationText());
        intent.putExtra(ZoneTrainingForegroundService.EXTRA_COLOR, serviceNotificationColor());
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                startForegroundService(intent);
            } else {
                startService(intent);
            }
            lastForegroundServiceUpdateAt = System.currentTimeMillis();
            log("Foreground service start/update requested. reason=" + reason
                    + ", status=" + status
                    + ", bpm=" + lastBpm
                    + ", interactive=" + isDeviceInteractive() + ".");
        } catch (RuntimeException error) {
            log("Foreground service start/update failed. reason=" + reason
                    + ", error=" + error.getClass().getSimpleName()
                    + ": " + error.getMessage());
        }
    }

    private void maybeUpdateTrainingForegroundService(String reason) {
        long now = System.currentTimeMillis();
        if (now - lastForegroundServiceUpdateAt < FOREGROUND_SERVICE_UPDATE_MS) {
            return;
        }
        startTrainingForegroundService(reason);
    }

    private void stopTrainingForegroundService(String reason) {
        Intent intent = new Intent(this, ZoneTrainingForegroundService.class);
        intent.setAction(ZoneTrainingForegroundService.ACTION_STOP);
        try {
            startService(intent);
            log("Foreground service stop requested. reason=" + reason + ".");
        } catch (RuntimeException error) {
            log("Foreground service stop failed. reason=" + reason
                    + ", error=" + error.getClass().getSimpleName()
                    + ": " + error.getMessage());
        }
    }

    private String statusForService(String reason) {
        if (activeWorkout == ActiveWorkout.NORWEGIAN_4X4) {
            return fourByFourNotificationStatus();
        }
        if (activeWorkout == ActiveWorkout.ZONE2 && lastBpm > 0) {
            return stateLabel(currentHrState()) + " (" + reason + ")";
        }
        return status + " (" + reason + ")";
    }

    private void setupNotificationChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            return;
        }
        NotificationChannel channel = new NotificationChannel(
                NOTIFICATION_CHANNEL_ID,
                "Zone2Trainer",
                NotificationManager.IMPORTANCE_LOW);
        channel.setDescription("Live Zone2Trainer status while WHOOP streaming is active.");
        channel.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
        NotificationManager manager = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (manager != null) {
            manager.createNotificationChannel(channel);
        }
    }

    private void requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, REQUEST_NOTIFICATION_PERMISSION);
        }
    }

    private void updateNotification() {
        if (!hasActiveConnection() && !scanning && !reconnecting) {
            cancelNotification();
            return;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            return;
        }

        cancelNotification();
        startTrainingForegroundService("Notification update");
    }

    private void cancelNotification() {
        NotificationManager manager = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (manager != null) {
            manager.cancel(NOTIFICATION_ID);
        }
    }

    private String notificationTitle(HrState state) {
        if (activeWorkout == ActiveWorkout.NORWEGIAN_4X4) {
            return "Norwegian 4x4";
        }
        if (activeWorkout == ActiveWorkout.ZONE2) {
            return "Zone2Trainer";
        }
        if (reconnecting) {
            return "Reconnecting WHOOP";
        }
        if (state == HrState.BELOW) {
            return "Zone 1 - speed up";
        }
        if (state == HrState.ABOVE) {
            return "Zone 3 - slow down";
        }
        if (state == HrState.IN_ZONE) {
            return "Zone 2 - hold steady";
        }
        return "Zone2Trainer";
    }

    private String notificationDirective(HrState state) {
        if (activeWorkout == ActiveWorkout.NORWEGIAN_4X4) {
            return fourByFourNotificationStatus();
        }
        if (activeWorkout != ActiveWorkout.ZONE2) {
            return hasActiveConnection() ? "WHOOP connected" : "Waiting for heart rate";
        }
        if (reconnecting) {
            return "Scanning again";
        }
        if (state == HrState.BELOW) {
            return "Faster";
        }
        if (state == HrState.ABOVE) {
            return "Slow";
        }
        if (state == HrState.IN_ZONE) {
            return "Correct";
        }
        return "Waiting for heart rate";
    }

    private String serviceNotificationTitle() {
        if (activeWorkout == ActiveWorkout.NORWEGIAN_4X4) {
            return "Norwegian 4x4";
        }
        if (activeWorkout == ActiveWorkout.ZONE2) {
            return "Zone2Trainer";
        }
        if (reconnecting) {
            return "Reconnecting WHOOP";
        }
        if (scanning) {
            return "Scanning for WHOOP";
        }
        return "WHOOP connected";
    }

    private String serviceNotificationText() {
        if (activeWorkout == ActiveWorkout.NORWEGIAN_4X4) {
            return fourByFourNotificationStatus();
        }
        if (activeWorkout == ActiveWorkout.ZONE2) {
            HrState state = currentHrState();
            return (lastBpm > 0 ? lastBpm + " BPM" : status) + " - " + notificationDirective(state);
        }
        if (lastBpm > 0) {
            return "WHOOP connected - " + lastBpm + " BPM";
        }
        return status;
    }

    private int serviceNotificationColor() {
        if (activeWorkout == ActiveWorkout.NORWEGIAN_4X4) {
            return directiveColor();
        }
        if (activeWorkout == ActiveWorkout.ZONE2) {
            return colorForState(currentHrState());
        }
        return COLOR_BLUE;
    }

    private String fourByFourNotificationStatus() {
        String bpm = lastBpm > 0 ? " - " + lastBpm + " BPM" : "";
        if (activeWorkout != ActiveWorkout.NORWEGIAN_4X4) {
            return fourByFourDirective;
        }
        return fourByFourPhaseLabel() + " - " + fourByFourTimerLabel() + " left" + bpm;
    }

    private String fourByFourPhaseLabel() {
        if (activeWorkout != ActiveWorkout.NORWEGIAN_4X4) {
            return "READY";
        }
        if (fourByFourPhase == FourByFourPhase.WARMUP) {
            return "WARM-UP";
        }
        if (fourByFourPhase == FourByFourPhase.INTERVAL) {
            return "INTERVAL " + fourByFourIntervalIndex + "/4";
        }
        if (fourByFourPhase == FourByFourPhase.RECOVERY) {
            return "RECOVERY " + fourByFourIntervalIndex + "/3";
        }
        return "COOLDOWN";
    }

    private String fourByFourTimerLabel() {
        if (activeWorkout != ActiveWorkout.NORWEGIAN_4X4 || fourByFourPhaseStartedAt <= 0) {
            return formatDuration(fourByFourWarmupMinutes * ONE_MINUTE_MS);
        }
        long remaining = Math.max(0, fourByFourPhaseDuration() - (System.currentTimeMillis() - fourByFourPhaseStartedAt));
        return formatDuration(remaining);
    }

    private String formatDuration(long millis) {
        long totalSeconds = Math.max(0, (long) Math.ceil(millis / 1000.0));
        long minutes = totalSeconds / 60;
        long seconds = totalSeconds % 60;
        return String.format(Locale.US, "%02d:%02d", minutes, seconds);
    }

    private boolean canStartFourByFour() {
        return hasActiveConnection() && lastBpm > 0 && fourByFourMaxHr > 0;
    }

    private String fourByFourActionLabel() {
        if (activeWorkout == ActiveWorkout.NORWEGIAN_4X4) {
            return "End Norwegian 4x4";
        }
        if (!hasActiveConnection() || lastBpm <= 0) {
            return "Connect WHOOP from Home";
        }
        if (fourByFourMaxHr <= 0) {
            return "Set max HR first";
        }
        return "Start Norwegian 4x4";
    }

    private String fourByFourReadyLabel() {
        if (activeWorkout == ActiveWorkout.NORWEGIAN_4X4) {
            return "Active";
        }
        if (!hasActiveConnection() || lastBpm <= 0) {
            return "Needs WHOOP";
        }
        if (fourByFourMaxHr <= 0) {
            return "Needs max HR";
        }
        return "Ready";
    }

    private int fourByFourReadyColor() {
        if (activeWorkout == ActiveWorkout.NORWEGIAN_4X4) {
            return COLOR_GOOD;
        }
        if (canStartFourByFour()) {
            return Color.WHITE;
        }
        return COLOR_PINK;
    }

    private String fourByFourTargetLabel() {
        if (fourByFourMaxHr <= 0) {
            return "Set max HR in Me to calculate 4x4 targets.";
        }
        if (fourByFourPhase == FourByFourPhase.INTERVAL) {
            return "Build " + hrPercent(85) + "-" + hrPercent(90)
                    + " bpm, hold " + hrPercent(90) + "-" + hrPercent(95) + " bpm";
        }
        if (fourByFourPhase == FourByFourPhase.WARMUP || fourByFourPhase == FourByFourPhase.RECOVERY) {
            return "Target " + hrPercent(60) + "-" + hrPercent(70)
                    + " bpm, warm-up warning above " + hrPercent(80) + " bpm";
        }
        return "Cooldown easy. Let heart rate fall naturally.";
    }

    private String fourByFourSettingsSummary() {
        return "Warm-up " + fourByFourWarmupMinutes + " min"
                + " - Max HR " + (fourByFourMaxHr > 0 ? fourByFourMaxHr : "--");
    }

    private String fourByFourSettingsPreview() {
        if (fourByFourMaxHr <= 0) {
            return "Set Max HR to preview warm-up, recovery, and interval targets.";
        }
        return "Warm-up/recovery " + hrPercent(60) + "-" + hrPercent(70)
                + " bpm - Build " + hrPercent(85) + "-" + hrPercent(90)
                + " - Hold " + hrPercent(90) + "-" + hrPercent(95)
                + " - Too recovered below " + hrPercent(50) + ".";
    }

    private int directiveColor() {
        if (activeWorkout != ActiveWorkout.NORWEGIAN_4X4) {
            return COLOR_BLUE;
        }
        if (fourByFourDirective.toLowerCase(Locale.US).contains("slow")
                || fourByFourDirective.toLowerCase(Locale.US).contains("too hard")) {
            return COLOR_PINK;
        }
        if (fourByFourDirective.toLowerCase(Locale.US).contains("hold")
                || fourByFourDirective.toLowerCase(Locale.US).contains("good")) {
            return COLOR_GOOD;
        }
        return COLOR_BLUE;
    }

    private int hrPercent(int percent) {
        return Math.round(fourByFourMaxHr * (percent / 100f));
    }

    private String toolStatus(ActiveWorkout mode) {
        if (activeWorkout == mode) {
            return "ACTIVE";
        }
        if (mode == ActiveWorkout.NORWEGIAN_4X4 && fourByFourMaxHr <= 0) {
            return "NEEDS MAX HR";
        }
        if (!hasActiveConnection() || lastBpm <= 0) {
            return "NEEDS WHOOP";
        }
        return "READY";
    }

    private void loadSettings() {
        displayName = prefs.getString("displayName", displayName);
        int storedVersion = prefs.getInt("settingsVersion", 0);
        zone0High = prefs.getInt("zone0High", zone0High);
        zone1Low = prefs.getInt("zone1Low", zone1Low);
        zone2Low = prefs.getInt("zone2Low", zone2Low);
        zone2High = prefs.getInt("zone2High", zone2High);
        zone3High = prefs.getInt("zone3High", zone3High);
        zone4High = prefs.getInt("zone4High", zone4High);
        fourByFourMaxHr = prefs.getInt("fourByFourMaxHr", fourByFourMaxHr);
        fourByFourWarmupMinutes = clamp(prefs.getInt("fourByFourWarmupMinutes", fourByFourWarmupMinutes), 1, 10);
        loadActiveWorkoutState();
        normalizeZones();
        if (storedVersion < SETTINGS_VERSION) {
            saveSettings();
        }
    }

    private void saveSettings() {
        prefs.edit()
                .putInt("settingsVersion", SETTINGS_VERSION)
                .putString("displayName", displayName)
                .putInt("zone0High", zone0High)
                .putInt("zone1Low", zone1Low)
                .putInt("zone2Low", zone2Low)
                .putInt("zone2High", zone2High)
                .putInt("zone3High", zone3High)
                .putInt("zone4High", zone4High)
                .putInt("fourByFourMaxHr", fourByFourMaxHr)
                .putInt("fourByFourWarmupMinutes", fourByFourWarmupMinutes)
                .apply();
    }

    private void loadActiveWorkoutState() {
        String modeName = prefs.getString("activeWorkout", ActiveWorkout.NONE.name());
        try {
            activeWorkout = ActiveWorkout.valueOf(modeName);
        } catch (IllegalArgumentException error) {
            activeWorkout = ActiveWorkout.NONE;
        }
        if (activeWorkout == ActiveWorkout.NORWEGIAN_4X4) {
            String phaseName = prefs.getString("fourByFourPhase", FourByFourPhase.WARMUP.name());
            try {
                fourByFourPhase = FourByFourPhase.valueOf(phaseName);
            } catch (IllegalArgumentException error) {
                fourByFourPhase = FourByFourPhase.WARMUP;
            }
            fourByFourIntervalIndex = prefs.getInt("fourByFourIntervalIndex", 0);
            fourByFourPhaseStartedAt = prefs.getLong("fourByFourPhaseStartedAt", 0);
            fourByFourDirective = prefs.getString("fourByFourDirective", fourByFourDirective);
            if (fourByFourPhaseStartedAt <= 0) {
                activeWorkout = ActiveWorkout.NONE;
            }
        }
    }

    private void saveActiveWorkoutState() {
        SharedPreferences.Editor editor = prefs.edit()
                .putString("activeWorkout", activeWorkout.name())
                .putString("fourByFourPhase", fourByFourPhase.name())
                .putInt("fourByFourIntervalIndex", fourByFourIntervalIndex)
                .putLong("fourByFourPhaseStartedAt", fourByFourPhaseStartedAt)
                .putString("fourByFourDirective", fourByFourDirective);
        if (activeWorkout == ActiveWorkout.NONE) {
            editor.putLong("fourByFourPhaseStartedAt", 0);
        }
        editor.apply();
    }

    private void normalizeZones() {
        if (zone1Low <= 0) zone1Low = zone0High;
        if (zone2Low <= zone1Low) zone2Low = zone1Low + 1;
        if (zone2High <= zone2Low) zone2High = zone2Low + 1;
        if (zone3High <= zone2High) zone3High = zone2High + 1;
        if (zone4High <= zone3High) zone4High = zone3High + 1;
        zone0High = Math.min(zone0High, zone1Low);
    }

    private int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }

    private HrState currentHrState() {
        if (lastBpm <= 0) {
            return HrState.UNKNOWN;
        }
        return currentHrStateForBpm(lastBpm);
    }

    private HrState currentHrStateForBpm(int bpm) {
        if (bpm < zone2Low) {
            return HrState.BELOW;
        }
        if (bpm > zone2High) {
            return HrState.ABOVE;
        }
        return HrState.IN_ZONE;
    }

    private String stateLabel(HrState state) {
        if (state == HrState.BELOW) return "Zone 1 - speed up";
        if (state == HrState.ABOVE) return "Zone 3 - slow down";
        if (state == HrState.IN_ZONE) return "Zone 2 - hold steady";
        return status;
    }

    private String lastBpmText() {
        return lastBpm > 0 ? String.valueOf(lastBpm) : "--";
    }

    private String cueName(int rawResourceId) {
        if (rawResourceId == R.raw.faster) {
            return "faster";
        }
        if (rawResourceId == R.raw.slow) {
            return "slow";
        }
        if (rawResourceId == R.raw.correct) {
            return "correct";
        }
        return "unknown";
    }

    private String audioFocusRequestResultName(int result) {
        if (result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
            return "GRANTED(" + result + ")";
        }
        if (result == AudioManager.AUDIOFOCUS_REQUEST_FAILED) {
            return "FAILED(" + result + ")";
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                && result == AudioManager.AUDIOFOCUS_REQUEST_DELAYED) {
            return "DELAYED(" + result + ")";
        }
        return "UNKNOWN(" + result + ")";
    }

    private String audioFocusName(int focusChange) {
        if (focusChange == AudioManager.AUDIOFOCUS_GAIN) {
            return "GAIN";
        }
        if (focusChange == AudioManager.AUDIOFOCUS_LOSS) {
            return "LOSS";
        }
        if (focusChange == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) {
            return "LOSS_TRANSIENT";
        }
        if (focusChange == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK) {
            return "LOSS_TRANSIENT_CAN_DUCK";
        }
        return "UNKNOWN(" + focusChange + ")";
    }

    private boolean isDeviceInteractive() {
        PowerManager powerManager = (PowerManager) getSystemService(Context.POWER_SERVICE);
        return powerManager == null || powerManager.isInteractive();
    }

    private boolean hasActiveConnection() {
        return streaming || bluetoothGatt != null;
    }

    private boolean ignoreStaleGatt(BluetoothGatt gatt, String eventName) {
        if (gatt != null && gatt == bluetoothGatt) {
            return false;
        }
        log("Ignoring stale GATT " + eventName
                + ". instance=" + instanceId
                + ", hasCurrentGatt=" + (bluetoothGatt != null) + ".");
        return true;
    }

    private void refreshVisible() {
        mainHandler.post(() -> {
            if (currentScreen == Screen.HOME) {
                renderHome();
            } else if (currentScreen == Screen.TRAINER) {
                renderTrainer();
            } else if (currentScreen == Screen.FOUR_BY_FOUR) {
                renderFourByFour();
            } else {
                renderMe();
            }
        });
    }

    private void log(String message) {
        Log.d(TAG, message);
        String line = timeFormat.format(new Date()) + "  " + message;
        if (logBuffer.length() > 12_000) {
            logBuffer.delete(0, 4_000);
        }
        logBuffer.append(line).append('\n');
        mainHandler.post(() -> {
            if (logText != null) {
                logText.setText(logBuffer.toString());
            }
        });
    }

    private void addDebugLogPanel() {
        LinearLayout panel = glassPanel(16);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(14), dp(12), dp(14), dp(12));
        LinearLayout.LayoutParams params = matchWrap();
        params.setMargins(0, dp(14), 0, 0);
        content.addView(panel, params);
        panel.addView(label("DEBUG LOG", 10, 0x88FFFFFF));
        logText = text(logBuffer.toString(), 10, 0xBBDDDFE8, Typeface.NORMAL);
        logText.setTypeface(Typeface.MONOSPACE);
        ScrollView scroller = new ScrollView(this);
        scroller.addView(logText);
        panel.addView(scroller, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(94)));
    }

    private LinearLayout toolCard(String title, String subtitle, String icon, boolean enabled, String statusLabel, View.OnClickListener click) {
        LinearLayout card = glassPanel(20);
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setPadding(dp(14), dp(14), dp(16), dp(14));
        card.setAlpha(enabled ? 1f : 0.7f);
        LinearLayout.LayoutParams params = matchWrap();
        params.setMargins(0, 0, 0, dp(10));
        card.setLayoutParams(params);
        TextView iconView = roundedSquare(icon, enabled ? COLOR_PINK : 0x22FFFFFF, 54);
        card.addView(iconView);
        LinearLayout copy = column();
        LinearLayout.LayoutParams copyParams = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        copyParams.setMargins(dp(14), 0, dp(8), 0);
        card.addView(copy, copyParams);
        TextView titleView = text(title, 16, Color.WHITE, Typeface.BOLD);
        titleView.setLetterSpacing(-0.005f);
        copy.addView(titleView);
        copy.addView(label(subtitle, 12, 0x99FFFFFF));
        int statusFill = "ACTIVE".equals(statusLabel) ? 0x337DFFB1 : 0x14FFFFFF;
        int statusColor = "ACTIVE".equals(statusLabel) ? COLOR_GOOD : 0x99FFFFFF;
        card.addView(capsule(statusLabel, statusColor, statusFill));
        if (enabled && statusLabel.length() < 0) {
            TextView chev = text("›", 26, 0x99FFFFFF, Typeface.NORMAL);
            chev.setPadding(dp(6), 0, dp(2), dp(4));
            card.addView(chev);
        } else if (!enabled && statusLabel.length() < 0) {
            TextView soon = capsule("SOON", 0x99FFFFFF, 0x14FFFFFF);
            card.addView(soon);
        }
        if (enabled) {
            card.setOnClickListener(click);
        }
        return card;
    }

    private TextView cueButton(String label, int rawResource) {
        TextView button = capsule(label, Color.WHITE, 0x14FFFFFF);
        button.setGravity(Gravity.CENTER);
        button.setOnClickListener(view -> playAudioCue("Manual " + label + " test", rawResource));
        return button;
    }

    private TextView ctaButton(String label, boolean primary) {
        TextView view = text(label, 15, Color.WHITE, Typeface.BOLD);
        view.setGravity(Gravity.CENTER);
        view.setLetterSpacing(0.02f);
        GradientDrawable bg;
        if (primary) {
            bg = new GradientDrawable(
                    GradientDrawable.Orientation.LEFT_RIGHT,
                    new int[]{COLOR_PINK, COLOR_PURPLE, COLOR_BLUE});
            bg.setStroke(dp(1), 0x33FFFFFF);
        } else {
            bg = new GradientDrawable(
                    GradientDrawable.Orientation.TOP_BOTTOM,
                    new int[]{0x1FFFFFFF, 0x0AFFFFFF});
            bg.setStroke(dp(1), 0x28FFFFFF);
            view.setTextColor(0xCCFFFFFF);
        }
        bg.setCornerRadius(dp(22));
        view.setBackground(bg);
        view.setMinHeight(dp(60));
        return view;
    }

    private LinearLayout bottomNav(Screen active) {
        LinearLayout nav = glassPanel(24);
        nav.setGravity(Gravity.CENTER);
        nav.setPadding(dp(8), dp(8), dp(8), dp(8));
        nav.addView(navItem("Home", "◉", active == Screen.HOME,
                view -> showScreen(Screen.HOME)), new LinearLayout.LayoutParams(0, dp(58), 1));
        nav.addView(navItem("Me", "○", active == Screen.ME,
                view -> showScreen(Screen.ME)), new LinearLayout.LayoutParams(0, dp(58), 1));
        return nav;
    }

    private LinearLayout navItem(String label, String glyph, boolean active, View.OnClickListener listener) {
        LinearLayout cell = column();
        cell.setGravity(Gravity.CENTER);
        cell.setPadding(0, dp(6), 0, dp(6));
        if (active) {
            GradientDrawable bg = new GradientDrawable(
                    GradientDrawable.Orientation.TOP_BOTTOM,
                    new int[]{0x33FF5D8F, 0x14FF5D8F});
            bg.setStroke(dp(1), 0x55FF5D8F);
            bg.setCornerRadius(dp(18));
            cell.setBackground(bg);
        }
        TextView glyphView = text(glyph, 18, active ? COLOR_PINK : 0x99FFFFFF, Typeface.NORMAL);
        glyphView.setGravity(Gravity.CENTER);
        if (active) {
            glyphView.setShadowLayer(dp(10), 0, 0, 0x99FF5D8F);
        }
        cell.addView(glyphView);
        TextView labelView = text(label, 11, active ? Color.WHITE : 0x99FFFFFF, Typeface.BOLD);
        labelView.setGravity(Gravity.CENTER);
        labelView.setLetterSpacing(0.06f);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(2);
        cell.addView(labelView, lp);
        cell.setOnClickListener(listener);
        return cell;
    }

    private TextView zonePill(HrState state) {
        TextView pill = text("", 13, Color.WHITE, Typeface.BOLD);
        pill.setGravity(Gravity.CENTER);
        pill.setPadding(dp(18), dp(10), dp(20), dp(10));
        pill.setLetterSpacing(0.02f);
        styleZonePill(pill, state);
        return pill;
    }

    private void styleZonePill(TextView pill, HrState state) {
        int accent = colorForState(state);
        SpannableStringBuilder sb = new SpannableStringBuilder();
        sb.append("●  ").append(stateLabel(state));
        sb.setSpan(new ForegroundColorSpan(accent), 0, 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        pill.setText(sb);
        pill.setTextColor(Color.WHITE);
        GradientDrawable bg = new GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{(accent & 0x00FFFFFF) | 0x33000000, (accent & 0x00FFFFFF) | 0x11000000});
        bg.setStroke(dp(1), (accent & 0x00FFFFFF) | 0x66000000);
        bg.setCornerRadius(dp(999));
        pill.setBackground(bg);
    }

    private void styleWorkoutPill(TextView pill, String labelText, int accent) {
        SpannableStringBuilder sb = new SpannableStringBuilder();
        sb.append("*  ").append(labelText);
        sb.setSpan(new ForegroundColorSpan(accent), 0, 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        pill.setText(sb);
        pill.setTextColor(Color.WHITE);
        GradientDrawable bg = new GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{(accent & 0x00FFFFFF) | 0x33000000, (accent & 0x00FFFFFF) | 0x11000000});
        bg.setStroke(dp(1), (accent & 0x00FFFFFF) | 0x66000000);
        bg.setCornerRadius(dp(999));
        pill.setBackground(bg);
    }

    private LinearLayout zoneDisplayRow(String tag, String name, String sub, int low, int high, boolean active) {
        LinearLayout row = glassPanel(14);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(10), dp(9), dp(10), dp(9));
        if (active) {
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(fillForState(currentHrState()));
            bg.setStroke(dp(1), colorForState(currentHrState()));
            bg.setCornerRadius(dp(14));
            row.setBackground(bg);
        }
        LinearLayout.LayoutParams params = matchWrap();
        params.setMargins(0, 0, 0, dp(8));
        row.setLayoutParams(params);
        row.addView(zoneTag(tag, active ? colorForState(currentHrState()) : 0x22FFFFFF));
        LinearLayout copy = column();
        LinearLayout.LayoutParams copyParams = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        copyParams.setMargins(dp(12), 0, dp(8), 0);
        row.addView(copy, copyParams);
        copy.addView(text(name, 14, active ? colorForState(currentHrState()) : Color.WHITE, Typeface.BOLD));
        copy.addView(label(sub, 11, 0x88FFFFFF));
        row.addView(text(low + " - " + high, 14, Color.WHITE, Typeface.BOLD));
        return row;
    }

    private TextView zoneTag(String label, int color) {
        TextView tag = text(label, 13, Color.WHITE, Typeface.BOLD);
        tag.setGravity(Gravity.CENTER);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(color);
        bg.setCornerRadius(dp(10));
        tag.setBackground(bg);
        tag.setMinWidth(dp(36));
        tag.setMinHeight(dp(36));
        return tag;
    }

    private TextView avatar(String name) {
        String initial = TextUtils.isEmpty(name) ? "F" : name.substring(0, 1).toUpperCase(Locale.US);
        return circleText(initial, COLOR_PINK, 42);
    }

    private TextView miniRing(String labelText, int color, int sizeDp) {
        TextView view = text(labelText, sizeDp >= 64 ? 11 : 10, Color.WHITE, Typeface.BOLD);
        view.setGravity(Gravity.CENTER);
        view.setLetterSpacing(0.12f);
        GradientDrawable outer = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                new int[]{color, COLOR_PURPLE});
        outer.setShape(GradientDrawable.OVAL);
        GradientDrawable inner = new GradientDrawable();
        inner.setColor(0xFF0E0820);
        inner.setShape(GradientDrawable.OVAL);
        LayerDrawable layered = new LayerDrawable(new Drawable[]{outer, inner});
        int insetPx = dp(3);
        layered.setLayerInset(1, insetPx, insetPx, insetPx, insetPx);
        view.setBackground(layered);
        view.setMinWidth(dp(sizeDp));
        view.setMinHeight(dp(sizeDp));
        return view;
    }

    private TextView circleText(String label, int color, int sizeDp) {
        TextView view = text(label, sizeDp > 48 ? 11 : 16, Color.WHITE, Typeface.BOLD);
        view.setGravity(Gravity.CENTER);
        GradientDrawable bg = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                new int[]{color, COLOR_PURPLE});
        bg.setShape(GradientDrawable.OVAL);
        view.setBackground(bg);
        view.setMinWidth(dp(sizeDp));
        view.setMinHeight(dp(sizeDp));
        return view;
    }

    private TextView roundedSquare(String label, int color, int sizeDp) {
        int textSize = sizeDp >= 60 ? 22 : sizeDp >= 50 ? 18 : 13;
        TextView view = text(label, textSize, Color.WHITE, Typeface.BOLD);
        view.setGravity(Gravity.CENTER);
        view.setLetterSpacing(-0.02f);
        GradientDrawable bg = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                new int[]{color, COLOR_PURPLE});
        bg.setStroke(dp(1), 0x33FFFFFF);
        bg.setCornerRadius(dp(16));
        view.setBackground(bg);
        view.setMinWidth(dp(sizeDp));
        view.setMinHeight(dp(sizeDp));
        return view;
    }

    private TextView roundButton(String label) {
        TextView view = text(label, 16, Color.WHITE, Typeface.BOLD);
        view.setGravity(Gravity.CENTER);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0x14FFFFFF);
        bg.setStroke(dp(1), 0x18FFFFFF);
        bg.setShape(GradientDrawable.OVAL);
        view.setBackground(bg);
        view.setMinWidth(dp(42));
        view.setMinHeight(dp(42));
        return view;
    }

    private TextView gradientPill(String labelText) {
        TextView view = text(labelText, 13, Color.WHITE, Typeface.BOLD);
        view.setGravity(Gravity.CENTER);
        view.setLetterSpacing(0.04f);
        view.setPadding(dp(20), dp(10), dp(20), dp(10));
        GradientDrawable bg = new GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{COLOR_PINK, COLOR_PURPLE, COLOR_BLUE});
        bg.setCornerRadius(dp(999));
        bg.setStroke(dp(1), 0x33FFFFFF);
        view.setBackground(bg);
        return view;
    }

    private TextView capsule(String label, int textColor, int fill) {
        TextView view = text(label, 12, textColor, Typeface.BOLD);
        view.setGravity(Gravity.CENTER);
        view.setPadding(dp(12), dp(8), dp(12), dp(8));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(fill);
        bg.setStroke(dp(1), 0x18FFFFFF);
        bg.setCornerRadius(dp(999));
        view.setBackground(bg);
        return view;
    }

    private LinearLayout glassPanel(int radiusDp) {
        LinearLayout view = new LinearLayout(this);
        GradientDrawable bg = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0x1FFFFFFF, 0x0CFFFFFF});
        bg.setStroke(dp(1), 0x26FFFFFF);
        bg.setCornerRadius(dp(radiusDp));
        view.setBackground(bg);
        return view;
    }

    private LinearLayout glassPanelTinted(int radiusDp, int tintColor) {
        LinearLayout view = new LinearLayout(this);
        int translucent = (tintColor & 0x00FFFFFF) | 0x22000000;
        GradientDrawable bg = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{translucent, 0x14FFFFFF});
        bg.setStroke(dp(1), (tintColor & 0x00FFFFFF) | 0x55000000);
        bg.setCornerRadius(dp(radiusDp));
        view.setBackground(bg);
        return view;
    }

    private LinearLayout row() {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        return row;
    }

    private LinearLayout column() {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        return col;
    }

    private TextView text(String value, int sp, int color, int style) {
        TextView tv = new TextView(this);
        tv.setText(value);
        tv.setTextSize(sp);
        tv.setTextColor(color);
        tv.setIncludeFontPadding(true);
        tv.setTypeface(Typeface.create("sans-serif", style));
        return tv;
    }

    private TextView label(String value, int sp, int color) {
        TextView tv = text(value, sp, color, Typeface.NORMAL);
        return tv;
    }

    private TextView label(String value, int sp, int color, float letterSpacing) {
        TextView tv = text(value, sp, color, Typeface.BOLD);
        tv.setLetterSpacing(letterSpacing);
        return tv;
    }

    private EditText editText(String value, boolean numeric) {
        EditText edit = new EditText(this);
        edit.setText(value);
        edit.setTextColor(Color.WHITE);
        edit.setTextSize(14);
        edit.setSingleLine(true);
        edit.setSelectAllOnFocus(true);
        edit.setPadding(dp(10), 0, dp(10), 0);
        edit.setInputType(numeric ? InputType.TYPE_CLASS_NUMBER : InputType.TYPE_CLASS_TEXT);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0x08FFFFFF);
        bg.setStroke(dp(1), 0x20FFFFFF);
        bg.setCornerRadius(dp(8));
        edit.setBackground(bg);
        edit.setMinWidth(dp(numeric ? 54 : 180));
        edit.setMinHeight(dp(36));
        return edit;
    }

    private LinearLayout.LayoutParams matchWrap() {
        return new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    private void addWeightSpacer() {
        SpaceView spacer = new SpaceView(this);
        content.addView(spacer, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1));
    }

    private int parseInt(EditText editText, int fallback) {
        try {
            return Integer.parseInt(editText.getText().toString().trim());
        } catch (NumberFormatException error) {
            return fallback;
        }
    }

    private String safeName(String value) {
        String trimmed = value == null ? "" : value.trim();
        return TextUtils.isEmpty(trimmed) ? "Runner" : trimmed;
    }

    private int colorForZoneTag(String tag) {
        if ("1".equals(tag)) return COLOR_BLUE;
        if ("2".equals(tag)) return COLOR_GOOD;
        if ("3".equals(tag)) return COLOR_PINK;
        if ("4".equals(tag)) return COLOR_PURPLE;
        if ("5".equals(tag)) return 0xFFFF9B5F;
        return 0x22FFFFFF;
    }

    private int colorForState(HrState state) {
        if (state == HrState.BELOW) return COLOR_BLUE;
        if (state == HrState.ABOVE) return COLOR_PINK;
        if (state == HrState.IN_ZONE) return COLOR_GOOD;
        return Color.WHITE;
    }

    private int fillForState(HrState state) {
        if (state == HrState.BELOW) return 0x3340C8FF;
        if (state == HrState.ABOVE) return 0x33FF5D8F;
        if (state == HrState.IN_ZONE) return 0x337DFFB1;
        return 0x14FFFFFF;
    }

    private int glowForState(HrState state) {
        if (state == HrState.BELOW) return 0x9940C8FF;
        if (state == HrState.ABOVE) return 0x99FF5D8F;
        if (state == HrState.IN_ZONE) return 0x997DFFB1;
        return 0x00000000;
    }

    private String valueOrUnknown(String value) {
        return TextUtils.isEmpty(value) ? "unknown" : value;
    }

    private String stateName(int state) {
        if (state == BluetoothProfile.STATE_CONNECTED) return "CONNECTED";
        if (state == BluetoothProfile.STATE_CONNECTING) return "CONNECTING";
        if (state == BluetoothProfile.STATE_DISCONNECTED) return "DISCONNECTED";
        if (state == BluetoothProfile.STATE_DISCONNECTING) return "DISCONNECTING";
        return String.valueOf(state);
    }

    private String bytesToHex(byte[] value) {
        if (value == null) return "null";
        StringBuilder builder = new StringBuilder();
        for (byte item : value) {
            if (builder.length() > 0) builder.append(' ');
            builder.append(String.format(Locale.US, "%02X", item));
        }
        return builder.toString();
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private static final int COLOR_BG = Color.rgb(10, 6, 18);
    private static final int COLOR_PINK = 0xFFFF5D8F;
    private static final int COLOR_PURPLE = 0xFF7C5CFF;
    private static final int COLOR_BLUE = 0xFF40C8FF;
    private static final int COLOR_GOOD = 0xFF7DFFB1;

    private final class AuroraView extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

        AuroraView(Context context) {
            super(context);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            int w = getWidth();
            int h = getHeight();

            // Base gradient — deep plum into ink
            paint.setShader(new LinearGradient(0, 0, w, h,
                    new int[]{0xFF0A0612, 0xFF15092A, 0xFF06121E},
                    new float[]{0f, 0.55f, 1f},
                    Shader.TileMode.CLAMP));
            canvas.drawRect(0, 0, w, h, paint);

            // Upper-right purple bloom — soft radial falloff
            paint.setShader(new RadialGradient(
                    w * 0.92f, -h * 0.04f, w * 0.95f,
                    new int[]{0x997C5CFF, 0x4C7C5CFF, 0x117C5CFF, 0x00000000},
                    new float[]{0f, 0.32f, 0.62f, 1f},
                    Shader.TileMode.CLAMP));
            canvas.drawRect(0, 0, w, h, paint);

            // Left pink bloom
            paint.setShader(new RadialGradient(
                    -w * 0.12f, h * 0.30f, w * 0.85f,
                    new int[]{0x77FF5D8F, 0x33FF5D8F, 0x00000000},
                    new float[]{0f, 0.5f, 1f},
                    Shader.TileMode.CLAMP));
            canvas.drawRect(0, 0, w, h, paint);

            // Bottom cyan bloom
            paint.setShader(new RadialGradient(
                    w * 0.55f, h * 1.06f, w * 1.05f,
                    new int[]{0x5540C8FF, 0x2240C8FF, 0x00000000},
                    new float[]{0f, 0.45f, 1f},
                    Shader.TileMode.CLAMP));
            canvas.drawRect(0, 0, w, h, paint);

            // Subtle top vignette to anchor the status bar area
            paint.setShader(new LinearGradient(0, 0, 0, h * 0.18f,
                    0x66000000, 0x00000000,
                    Shader.TileMode.CLAMP));
            canvas.drawRect(0, 0, w, h * 0.18f, paint);

            paint.setShader(null);
        }
    }

    private final class GaugeView extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rect = new RectF();
        private int bpm = -1;
        private HrState state = HrState.UNKNOWN;
        private int low = zone2Low;
        private int high = zone2High;

        GaugeView(Context context) {
            super(context);
        }

        void setValues(int bpm, HrState state, int low, int high) {
            this.bpm = bpm;
            this.state = state;
            this.low = low;
            this.high = high;
            invalidate();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float size = Math.min(getWidth(), getHeight());
            float pad = dp(18);
            rect.set(pad, pad, size - pad, size - pad);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeWidth(dp(14));
            paint.setColor(0x12FFFFFF);
            canvas.drawArc(rect, 0, 360, false, paint);

            int min = minGaugeBpm();
            int max = maxGaugeBpm(min);
            float startAngle = angleForValue(min, min, max);
            float lowAngle = angleForValue(low, min, max);
            float highAngle = angleForValue(high, min, max);
            float endAngle = angleForValue(max, min, max);

            paint.setColor(COLOR_BLUE);
            canvas.drawArc(rect, startAngle, Math.max(1f, lowAngle - startAngle), false, paint);
            paint.setColor(COLOR_GOOD);
            canvas.drawArc(rect, lowAngle, Math.max(1f, highAngle - lowAngle), false, paint);
            paint.setColor(COLOR_PINK);
            canvas.drawArc(rect, highAngle, Math.max(1f, endAngle - highAngle), false, paint);

            if (bpm > 0) {
                float angle = angleForValue(bpm, min, max);
                double radians = Math.toRadians(angle);
                float cx = size / 2f + (float) Math.cos(radians) * (rect.width() / 2f);
                float cy = size / 2f + (float) Math.sin(radians) * (rect.height() / 2f);
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(fillForState(state));
                canvas.drawCircle(cx, cy, dp(15), paint);
                paint.setColor(Color.WHITE);
                canvas.drawCircle(cx, cy, dp(8), paint);
                paint.setColor(colorForState(state));
                canvas.drawCircle(cx, cy, dp(4), paint);
            }
        }

        private int minGaugeBpm() {
            return Math.max(35, low - Math.max(15, high - low));
        }

        private int maxGaugeBpm(int min) {
            return Math.max(high + Math.max(15, high - low), min + 40);
        }

        private float angleForValue(int value, int min, int max) {
            float t = Math.max(0f, Math.min(1f, (value - min) / (float) (max - min)));
            return -150f + t * 300f;
        }
    }

    private static final class SpaceView extends View {
        SpaceView(Context context) {
            super(context);
        }
    }

    /** TextView whose paint is filled with a horizontal multi-stop linear gradient. */
    private static final class GradientTextView extends TextView {
        private int[] gradientColors = {0xFFFF5D8F, 0xFF7C5CFF, 0xFF40C8FF};

        GradientTextView(Context context) {
            super(context);
            setIncludeFontPadding(false);
        }

        void setGradientColors(int... colors) {
            if (colors != null && colors.length >= 2) {
                this.gradientColors = colors;
            }
            applyShader(getWidth(), getHeight());
            invalidate();
        }

        @Override
        protected void onSizeChanged(int w, int h, int oldw, int oldh) {
            super.onSizeChanged(w, h, oldw, oldh);
            applyShader(w, h);
        }

        private void applyShader(int w, int h) {
            if (w <= 0) {
                return;
            }
            TextPaint paint = getPaint();
            paint.setShader(new LinearGradient(
                    0, 0, w, 0, gradientColors, null, Shader.TileMode.CLAMP));
        }
    }
}
