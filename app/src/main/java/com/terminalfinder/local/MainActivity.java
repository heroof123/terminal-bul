package com.terminalfinder.local;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Insets;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.text.InputFilter;
import android.text.InputType;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.net.InetAddress;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

public class MainActivity extends Activity {
    private static final int BACKGROUND = 0xfff3f7f4;
    private static final int SURFACE = Color.WHITE;
    private static final int INK = 0xff142d26;
    private static final int MUTED = 0xff4a655b;
    private static final int ACCENT = 0xff126747;
    private static final int TINT = 0xffe3f3e9;
    private static final int STROKE = 0xffd8e5dc;
    private static final int HERO_INK = 0xffb9decb;
    private static final int ALARM = 0xffa03326;
    private static final int NOTIFICATIONS_REQUEST = 11;
    private static final long ONLINE_WINDOW_MS = 40_000;
    private static final String RING_PENDING = "Komut gönderiliyor…";

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable tick = new Runnable() {
        @Override public void run() {
            refresh();
            handler.postDelayed(this, 1_000);
        }
    };

    private SharedPreferences prefs;
    private AlarmIdentity alarmIdentity;
    private AlarmSound previewSound;
    private final Runnable stopPreview = this::stopAlarmPreview;
    private EditText terminalName;
    private EditText groupKey;
    private EditText panelFingerprint;
    private Button authorityButton;
    private EditText manualIp;
    private TextView heroTitle;
    private TextView heroDetail;
    private TextView setupTitle;
    private TextView onlineCount;
    private LinearLayout setupFields;
    private LinearLayout manualFields;
    private LinearLayout deviceList;
    private Button startServiceButton;
    private Button stopServiceButton;
    private boolean notificationPromptOpen;
    private long startRequestUntil;
    private Button silence;
    private Button manualToggle;
    private List<DeviceRow> renderedDevices;
    private boolean renderedActive;
    private boolean renderedCanSend;

    private record DeviceRow(String id, String name, InetAddress address, int battery,
                             boolean online, String result) {
        static DeviceRow from(FinderService.Peer peer, long now) {
            return new DeviceRow(peer.id, peer.name, peer.addr, peer.battery,
                    now - peer.seenAt < ONLINE_WINDOW_MS, FinderService.results.get(peer.id));
        }
    }

    @Override protected void onCreate(Bundle savedState) {
        super.onCreate(savedState);
        prefs = getSharedPreferences(FinderService.PREF, MODE_PRIVATE);
        alarmIdentity = new AlarmIdentity(this);
        if (!prefs.contains("id")) {
            prefs.edit().putString("id", UUID.randomUUID().toString()).apply();
        }

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(BACKGROUND);
        scroll.setFillViewport(true);
        scroll.setFocusableInTouchMode(true);
        scroll.setDescendantFocusability(ViewGroup.FOCUS_BEFORE_DESCENDANTS);
        scroll.setVerticalScrollBarEnabled(false);
        FrameLayout viewport = new FrameLayout(this);
        scroll.addView(viewport);

        LinearLayout screen = column();
        screen.setPadding(dp(20), dp(14), dp(20), dp(24));
        int width = getResources().getConfiguration().screenWidthDp > 560 ? dp(560) : -1;
        viewport.addView(screen, new FrameLayout.LayoutParams(width, -2, Gravity.TOP | Gravity.CENTER_HORIZONTAL));

        add(screen, brandHeader(), 0);
        add(screen, statusCard(), 13);
        silence = button("Bu cihazın alarmını sustur", ALARM, Color.WHITE);
        silence.setOnClickListener(v -> startService(
                new Intent(this, FinderService.class).setAction(FinderService.STOP)));
        add(screen, silence, 12);
        add(screen, setupCard(), 14);
        add(screen, discoverySection(), 18);

        setContentView(scroll);
        applySystemInsets(scroll);
        scroll.requestFocus();
        refresh();
    }

    private View brandHeader() {
        LinearLayout header = row();
        RadarView mark = new RadarView(this, false);
        mark.setBackground(surface(TINT, 14, 0));
        header.addView(mark, new LinearLayout.LayoutParams(dp(46), dp(46)));
        LinearLayout labels = column();
        LinearLayout.LayoutParams labelsLayout = new LinearLayout.LayoutParams(0, -2, 1);
        labelsLayout.setMarginStart(dp(12));
        header.addView(labels, labelsLayout);
        add(labels, heading("Terminal Bul", 27, INK), 0);
        add(labels, caption("Yerel Wi-Fi ile cihaz bul", MUTED), 1);
        return header;
    }

    private View statusCard() {
        LinearLayout hero = row();
        hero.setMinimumHeight(dp(96));
        hero.setPadding(dp(18), dp(10), dp(10), dp(10));
        GradientDrawable gradient = new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{0xff123729, 0xff17583f});
        gradient.setCornerRadius(dp(23));
        hero.setBackground(gradient);

        LinearLayout labels = column();
        hero.addView(labels, new LinearLayout.LayoutParams(0, -2, 1));
        heroTitle = heading("", 22, Color.WHITE);
        heroTitle.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        heroDetail = caption("", HERO_INK);
        add(labels, heroTitle, 0);
        add(labels, heroDetail, 5);
        hero.addView(new RadarView(this, true), new LinearLayout.LayoutParams(dp(76), dp(76)));
        return hero;
    }

    private View setupCard() {
        LinearLayout card = card(16);
        setupTitle = heading("Cihaz kurulumu", 20, INK);
        add(card, setupTitle, 0);

        setupFields = column();
        terminalName = field("Örn. T-12", prefs.getString("name", ""),
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        terminalName.setFilters(new InputFilter[]{new InputFilter.LengthFilter(40)});
        terminalName.setImeOptions(EditorInfo.IME_ACTION_NEXT);
        addField(setupFields, "Cihaz adı", terminalName, 0);

        groupKey = field("En az " + Wire.MIN_GROUP_KEY_LENGTH + " karakter", prefs.getString("secret", ""),
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        groupKey.setFilters(new InputFilter[]{new InputFilter.LengthFilter(128)});
        groupKey.setImeOptions(EditorInfo.IME_ACTION_DONE | EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
        groupKey.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        addField(setupFields, "Ortak grup anahtarı", groupKey, 11);
        add(setupFields, caption("Arayacağın cihazlarda da aynı anahtarı kullan.", MUTED), 8);
        panelFingerprint = fingerprintField();
        if (!alarmIdentity.paired() && !alarmIdentity.waitingForPanel()) {
            addField(setupFields, "Panel tanıtma kodu", panelFingerprint, 11);
            add(setupFields, caption("Windows panelinde Panel tanıtma kodu düğmesinde görünür.", MUTED), 8);
        }

        startServiceButton = button("Kaydet ve aramayı başlat", ACCENT, Color.WHITE);
        startServiceButton.setOnClickListener(v -> enable());
        add(setupFields, startServiceButton, 14);
        add(card, setupFields, 10);

        stopServiceButton = button("Aramayı kapat", TINT, ACCENT);
        stopServiceButton.setOnClickListener(v -> {
            prefs.edit().putBoolean("enabled", false).apply();
            stopService(new Intent(this, FinderService.class));
        });
        add(card, stopServiceButton, 12);

        LinearLayout options = row();
        Button alarmSound = button("Alarm sesi", SURFACE, ACCENT);
        alarmSound.setOnClickListener(v -> showAlarmSoundOptions());
        options.addView(alarmSound, new LinearLayout.LayoutParams(0, -2, 1));

        Button battery = button("Pil ayarları", SURFACE, ACCENT);
        battery.setOnClickListener(v -> openBatterySettings());
        LinearLayout.LayoutParams batteryLayout = new LinearLayout.LayoutParams(0, -2, 1);
        batteryLayout.setMarginStart(dp(8));
        options.addView(battery, batteryLayout);
        add(card, options, 8);

        authorityButton = button("Alarm yetkisi", SURFACE, ACCENT);
        authorityButton.setOnClickListener(v -> showAlarmAuthority());
        add(card, authorityButton, 8);
        return card;
    }

    private View discoverySection() {
        LinearLayout section = column();
        LinearLayout header = row();
        TextView title = heading("Diğer terminaller", 21, INK);
        header.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        onlineCount = chip("", TINT, ACCENT);
        header.addView(onlineCount);
        add(section, header, 0);

        deviceList = column();
        add(section, deviceList, 10);
        LinearLayout actions = row();
        Button renew = button("Listeyi yenile", TINT, ACCENT);
        renew.setOnClickListener(v -> withService(FinderService::discover));
        actions.addView(renew, new LinearLayout.LayoutParams(0, -2, 1));
        manualToggle = button("IP ile ara", SURFACE, ACCENT);
        LinearLayout.LayoutParams manualLayout = new LinearLayout.LayoutParams(0, -2, 1);
        manualLayout.setMarginStart(dp(8));
        actions.addView(manualToggle, manualLayout);
        add(section, actions, 8);

        manualFields = card(15);
        manualIp = field("Örn. 192.168.1.25", "",
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        manualIp.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        manualIp.setOnEditorActionListener((v, action, event) -> {
            if (action != EditorInfo.IME_ACTION_SEARCH) return false;
            searchIp();
            return true;
        });
        addField(manualFields, "Hedef cihazın IP adresi", manualIp, 0);
        Button search = button("Cihazı ara", ACCENT, Color.WHITE);
        search.setOnClickListener(v -> searchIp());
        add(manualFields, search, 10);
        manualFields.setVisibility(View.GONE);
        add(section, manualFields, 8);
        manualToggle.setOnClickListener(v -> {
            boolean show = manualFields.getVisibility() != View.VISIBLE;
            manualFields.setVisibility(show ? View.VISIBLE : View.GONE);
            manualToggle.setText(show ? "IP aramasını kapat" : "IP ile ara");
            if (show) {
                manualFields.post(() -> manualFields.requestRectangleOnScreen(
                        new Rect(0, 0, manualFields.getWidth(), manualFields.getHeight()), false));
            } else {
                hideKeyboard(manualIp);
            }
        });
        return section;
    }

    private View emptyDevices(boolean running) {
        LinearLayout card = card(15);
        add(card, heading("Henüz terminal yok", 16, INK), 0);
        add(card, caption(running ? "Diğer cihazın aynı Wi-Fi ağında ve aramaya açık olduğundan emin ol."
                : "Aramayı başlattığında bulunan cihazlar burada görünür.", MUTED), 4);
        return card;
    }

    private View deviceCard(DeviceRow device, boolean active, boolean canSend) {
        LinearLayout card = card(15);
        LinearLayout header = row();
        TextView title = heading(device.name(), 18, INK);
        header.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        header.addView(chip(device.online() ? "Çevrimiçi" : "Çevrimdışı",
                device.online() ? TINT : BACKGROUND, device.online() ? ACCENT : MUTED));
        add(card, header, 0);
        String meta = device.address().getHostAddress();
        if (device.battery() >= 0) meta += "  •  Pil %" + device.battery();
        add(card, caption(meta, MUTED), 4);
        if (device.result() != null) add(card, caption(device.result(), MUTED), 7);

        if (canSend) {
            Button alarm = button("Alarm çaldır", TINT, ACCENT);
            alarm.setEnabled(active && device.online() && !RING_PENDING.equals(device.result()));
            alarm.setOnClickListener(v -> confirmAlarm(device, alarm));
            add(card, alarm, 10);
        }
        return card;
    }

    private void confirmAlarm(DeviceRow device, Button button) {
        new AlertDialog.Builder(this)
                .setTitle(device.name())
                .setMessage("Bu cihazda en fazla 60 saniye sürecek bir alarm çalsın mı?")
                .setNegativeButton("Vazgeç", null)
                .setPositiveButton("Alarm çal", (dialog, which) -> withService(service -> {
                    FinderService.Peer current = FinderService.peers.get(device.id());
                    if (current == null || SystemClock.elapsedRealtime() - current.seenAt >= ONLINE_WINDOW_MS) {
                        toast("Cihaz artık çevrimiçi değil.");
                        return;
                    }
                    service.ring(current);
                    button.setEnabled(false);
                })).show();
    }

    private void applySystemInsets(ScrollView scroll) {
        if (Build.VERSION.SDK_INT < 35) return;
        getWindow().setDecorFitsSystemWindows(false);
        WindowInsetsController controller = getWindow().getInsetsController();
        if (controller != null) {
            int lightBars = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                    | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
            controller.setSystemBarsAppearance(lightBars, lightBars);
        }
        scroll.setOnApplyWindowInsetsListener((view, insets) -> {
            Insets safe = insets.getInsets(WindowInsets.Type.systemBars()
                    | WindowInsets.Type.displayCutout() | WindowInsets.Type.ime());
            view.setPadding(safe.left, safe.top, safe.right, safe.bottom);
            return insets;
        });
        scroll.requestApplyInsets();
    }

    private void refresh() {
        boolean active = FinderService.instance != null;
        if (active) startRequestUntil = 0L;
        boolean starting = SystemClock.elapsedRealtime() < startRequestUntil;
        String title = active ? "Arama aktif" : "Arama kapalı";
        String detail = active ? FinderService.status : "Cihazını ayarlayıp aramayı başlat.";
        if (starting) {
            title = "Arama başlatılıyor";
            detail = "Kaydedilen cihaz ayarları yükleniyor.";
        }
        updateText(heroTitle, title);
        updateText(heroDetail, detail);
        startServiceButton.setEnabled(!starting && !notificationPromptOpen);
        updateText(setupTitle, active ? prefs.getString("name", "Bu cihaz") : "Cihaz kurulumu");
        setupFields.setVisibility(active ? View.GONE : View.VISIBLE);
        stopServiceButton.setVisibility(active ? View.VISIBLE : View.GONE);
        silence.setVisibility(FinderService.ringing ? View.VISIBLE : View.GONE);

        long now = SystemClock.elapsedRealtime();
        List<DeviceRow> devices = FinderService.peers.values().stream()
                .map(peer -> DeviceRow.from(peer, now))
                .sorted(Comparator.comparing(DeviceRow::online).reversed()
                        .thenComparing(DeviceRow::name, String.CASE_INSENSITIVE_ORDER)
                        .thenComparing(DeviceRow::id))
                .collect(java.util.stream.Collectors.toList());
        FinderService service = FinderService.instance;
        boolean canSend = service != null && service.canSendAlarm();
        updateText(authorityButton, alarmIdentity.waitingForPanel() ? "Panel eşleştirmesi bekleniyor"
                : !alarmIdentity.paired() ? "Panel tanıtma kodu gir"
                : canSend ? "Alarm yetkisi etkin" : "Panel eşleşti");
        if (active == renderedActive && canSend == renderedCanSend && devices.equals(renderedDevices)) return;
        renderedCanSend = canSend;
        renderedActive = active;
        renderedDevices = devices;
        long online = devices.stream().filter(DeviceRow::online).count();
        updateText(onlineCount, online + " çevrimiçi");
        deviceList.removeAllViews();
        if (devices.isEmpty()) add(deviceList, emptyDevices(active), 0);
        for (DeviceRow device : devices) add(deviceList, deviceCard(device, active, canSend), 8);
    }

    private void enable() {
        String name = terminalName.getText().toString().trim();
        String secret = groupKey.getText().toString().trim();
        if (name.isEmpty()) {
            terminalName.requestFocus();
            terminalName.setError("Bir cihaz adı gir.");
            return;
        }
        if (secret.length() < Wire.MIN_GROUP_KEY_LENGTH) {
            groupKey.requestFocus();
            groupKey.setError("Grup anahtarı en az " + Wire.MIN_GROUP_KEY_LENGTH + " karakter olmalı.");
            return;
        }
        if (panelFingerprint.length() > 0) {
            if (!saveFingerprint(panelFingerprint)) return;
            panelFingerprint.setText("");
        }
        hideKeyboard(groupKey);
        prefs.edit().putString("name", name).putString("secret", secret)
                .putBoolean("enabled", true).apply();
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            notificationPromptOpen = true;
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, NOTIFICATIONS_REQUEST);
        } else {
            launchService();
        }
    }

    private void launchService() {
        if (!FinderService.shouldRun(prefs) || FinderService.instance != null
                || SystemClock.elapsedRealtime() < startRequestUntil) return;
        try {
            FinderService.requestStart(this, "activity");
            startRequestUntil = SystemClock.elapsedRealtime() + 5_000L;
            refresh();
        } catch (RuntimeException error) {
            toast("Arama başlatılamadı.");
        }
    }

    @Override public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(requestCode, permissions, results);
        if (requestCode != NOTIFICATIONS_REQUEST) return;
        notificationPromptOpen = false;
        if (results.length == 0 || results[0] != PackageManager.PERMISSION_GRANTED) {
            toast("Alarmı Terminal Bul içinden susturabilirsin.");
        }
        launchService();
    }

    @Override protected void onResume() {
        super.onResume();
        if (!notificationPromptOpen) launchService();
        handler.post(tick);
    }

    @Override protected void onPause() {
        handler.removeCallbacks(tick);
        stopAlarmPreview();
        super.onPause();
    }

    private void searchIp() {
        String address = manualIp.getText().toString().trim();
        if (address.isEmpty()) {
            manualIp.setError("Bir IP adresi gir.");
            return;
        }
        hideKeyboard(manualIp);
        withService(service -> service.manual(address));
    }

    private void withService(ServiceAction action) {
        FinderService service = FinderService.instance;
        if (service == null) {
            toast("Önce aramayı başlat.");
            return;
        }
        action.run(service);
    }

    private interface ServiceAction {
        void run(FinderService service);
    }

    private void showAlarmAuthority() {
        if (!alarmIdentity.paired()) {
            openPanelSetup();
            return;
        }
        FinderService service = FinderService.instance;
        boolean operator = service != null && service.canSendAlarm();
        new AlertDialog.Builder(this)
                .setTitle("Alarm yetkisi")
                .setMessage(operator ? "Bu terminal kayıtlı IP adresindeyken diğer terminallerde alarm başlatabilir."
                        : "Panel eşleşti. Alarm gönderme yetkisini yönetici Windows panelinden atayabilir.")
                .setNeutralButton("Panel değiştir", (dialog, choice) -> openPanelSetup())
                .setNegativeButton("Kapat", null)
                .show();
    }

    private EditText fingerprintField() {
        EditText input = field("Örn. 1A2B-3C4D-5E6F-7890", "",
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS
                        | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        input.setFilters(new InputFilter[]{new InputFilter.LengthFilter(24)});
        return input;
    }

    private void openPanelSetup() {
        LinearLayout content = column();
        int inset = dp(20);
        content.setPadding(inset, dp(8), inset, 0);
        EditText code = fingerprintField();
        add(content, caption("Windows panelinde görünen tanıtma kodunu bir kez gir. Eşleştirme yerel ağ üzerinden tamamlanır.", MUTED), 0);
        add(content, code, 10);
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("Windows panelini tanıt")
                .setView(content).setPositiveButton("Kaydet", null).setNegativeButton("Vazgeç", null).show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            if (!saveFingerprint(code)) return;
            dialog.dismiss();
            refresh();
        });
    }

    private boolean saveFingerprint(EditText input) {
        try {
            alarmIdentity.expectPanel(input.getText().toString());
            return true;
        } catch (IllegalArgumentException invalid) {
            input.setError("Windows panelindeki 16 karakteri kontrol et.");
        } catch (IllegalStateException failed) {
            input.setError("Tanıtma kodu kaydedilemedi. Tekrar dene.");
        }
        input.requestFocus();
        return false;
    }

    private void showAlarmSoundOptions() {
        new AlertDialog.Builder(this)
                .setTitle("Alarm sesi")
                .setMessage("Alarm, telefonun alarm ses düzeyini kullanır. Buradan yeni tonu deneyebilirsin.")
                .setNeutralButton("Kapat", null)
                .setNegativeButton("Ses ayarları", (dialog, choice) ->
                        startActivity(new Intent(Settings.ACTION_SOUND_SETTINGS)))
                .setPositiveButton("3 saniye dene", (dialog, choice) -> previewAlarm())
                .show();
    }

    private void previewAlarm() {
        if (FinderService.ringing) return;
        stopAlarmPreview();
        try {
            previewSound = new AlarmSound();
            handler.postDelayed(stopPreview, 3_000);
        } catch (RuntimeException error) {
            toast("Alarm sesi çalınamadı.");
        }
    }

    private void stopAlarmPreview() {
        handler.removeCallbacks(stopPreview);
        if (previewSound == null) return;
        try {
            previewSound.close();
        } catch (RuntimeException ignored) {
        } finally {
            previewSound = null;
        }
    }

    private void openBatterySettings() {
        try {
            startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
        } catch (RuntimeException error) {
            toast("Pil ayarları açılamadı.");
        }
    }

    private void hideKeyboard(View view) {
        getSystemService(InputMethodManager.class).hideSoftInputFromWindow(view.getWindowToken(), 0);
    }

    private void toast(String message) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show();
    }

    private int dp(float amount) {
        return Math.round(amount * getResources().getDisplayMetrics().density);
    }

    private LinearLayout column() {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        return layout;
    }

    private LinearLayout row() {
        LinearLayout layout = new LinearLayout(this);
        layout.setGravity(Gravity.CENTER_VERTICAL);
        return layout;
    }

    private LinearLayout card(int padding) {
        LinearLayout layout = column();
        int inset = dp(padding);
        layout.setPadding(inset, inset, inset, inset);
        layout.setBackground(surface(SURFACE, 20, STROKE));
        return layout;
    }

    private void add(LinearLayout parent, View child, int margin) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.topMargin = dp(margin);
        parent.addView(child, params);
    }

    private GradientDrawable surface(int color, int radius, int outline) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(color);
        shape.setCornerRadius(dp(radius));
        if (outline != 0) shape.setStroke(dp(1), outline);
        return shape;
    }

    private TextView text(String label, int sp, int color, String family) {
        TextView view = new TextView(this);
        view.setText(label);
        view.setTextSize(sp);
        view.setTextColor(color);
        view.setTypeface(Typeface.create(family, Typeface.NORMAL));
        return view;
    }

    private TextView heading(String label, int size, int color) {
        TextView view = text(label, size, color, "sans-serif-medium");
        if (Build.VERSION.SDK_INT >= 28) view.setAccessibilityHeading(true);
        return view;
    }

    private TextView caption(String label, int color) {
        return text(label, 14, color, "sans-serif");
    }

    private TextView chip(String label, int fill, int color) {
        TextView view = text(label, 12, color, "sans-serif-medium");
        view.setPadding(dp(9), dp(4), dp(9), dp(4));
        view.setBackground(surface(fill, 30, 0));
        return view;
    }

    private Button button(String label, int color, int foreground) {
        Button button = new Button(this);
        button.setText(label);
        button.setAllCaps(false);
        button.setTextSize(14);
        button.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        button.setTextColor(new ColorStateList(new int[][]{new int[]{-android.R.attr.state_enabled}, new int[0]},
                new int[]{MUTED, foreground}));
        button.setGravity(Gravity.CENTER);
        button.setMinHeight(dp(48));
        button.setPadding(dp(12), dp(8), dp(12), dp(8));
        button.setStateListAnimator(null);
        button.setBackgroundTintList(null);
        GradientDrawable shape = surface(color, 12, color == SURFACE ? STROKE : 0);
        button.setBackground(new RippleDrawable(ColorStateList.valueOf(0x1f123729), shape, null));
        return button;
    }

    private EditText field(String hint, String value, int inputType) {
        EditText field = new EditText(this);
        field.setId(View.generateViewId());
        field.setSingleLine(true);
        field.setInputType(inputType);
        field.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
        field.setTextColor(INK);
        field.setHintTextColor(MUTED);
        field.setTextSize(16);
        field.setPadding(dp(13), dp(9), dp(13), dp(9));
        field.setMinHeight(dp(48));
        field.setBackgroundTintList(null);
        field.setBackground(surface(BACKGROUND, 12, STROKE));
        field.setOnFocusChangeListener((v, focused) -> field.setBackground(
                surface(BACKGROUND, 12, focused ? ACCENT : STROKE)));
        field.setHint(hint);
        field.setText(value);
        return field;
    }

    private void addField(LinearLayout parent, String title, EditText field, int margin) {
        TextView label = text(title, 14, INK, "sans-serif-medium");
        label.setLabelFor(field.getId());
        add(parent, label, margin);
        add(parent, field, 4);
    }

    private void updateText(TextView view, String value) {
        if (!TextUtils.equals(view.getText(), value)) view.setText(value);
    }

    private static final class RadarView extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final boolean hero;

        RadarView(Activity context, boolean hero) {
            super(context);
            this.hero = hero;
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        }

        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float size = Math.min(getWidth(), getHeight());
            canvas.save();
            canvas.translate(getWidth() * 0.5f, getHeight() * 0.5f);
            canvas.scale(size / 100f, size / 100f);

            paint.setColor(hero ? 0x368fe8b4 : 0xff75b898);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(hero ? 1.7f : 3);
            if (hero) canvas.drawCircle(0, 0, 43, paint);
            canvas.drawCircle(0, 0, hero ? 31 : 29, paint);
            canvas.drawCircle(0, 0, 17, paint);
            canvas.drawLine(-36, 0, 36, 0, paint);
            canvas.drawLine(0, -36, 0, 36, paint);

            paint.setColor(hero ? 0x489ef4bf : 0x48126747);
            paint.setStyle(Paint.Style.FILL);
            canvas.drawArc(-39, -39, 39, 39, -78, 47, true, paint);
            paint.setColor(hero ? 0xffa8f5c3 : ACCENT);
            canvas.drawCircle(0, 0, hero ? 3.5f : 5, paint);
            canvas.restore();
        }
    }
}
