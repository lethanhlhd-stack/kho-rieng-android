package vn.khorieng;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.net.Uri;
import android.content.SharedPreferences;
import android.content.pm.ResolveInfo;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.widget.ImageView;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Build;
import android.os.Bundle;
import android.text.InputType;
import android.util.Base64;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;

public class MainActivity extends Activity {
    private int INK = Color.rgb(241, 247, 253);
    private int PAPER = Color.rgb(13, 23, 34);
    private int SURFACE = Color.rgb(29, 44, 59);
    private int ACCENT = Color.rgb(130, 229, 197);
    private int MUTED = Color.rgb(166, 190, 207);
    private SharedPreferences preferences;
    private LinearLayout root;
    private boolean settingsScreen;
    private boolean pickerScreen;
    private boolean pinScreen;
    private android.os.CancellationSignal biometricRequest;
    private LinearLayout body;
    private AlertDialog pinDialog;
    private final Set<AlertDialog> openDialogs = new HashSet<>();
    private final android.content.BroadcastReceiver screenOff = new android.content.BroadcastReceiver() {
        @Override
        public void onReceive(android.content.Context context, Intent intent) {
            if (Intent.ACTION_SCREEN_OFF.equals(intent.getAction())) endUnlockSession();
        }
    };
    private boolean privateScreen;
    private String stagedExportName;
    private String pendingClone;
    private String uninstallPackage;
    private boolean cloning;
    private boolean resumed;
    private int systemRequest;
    private static final int INSTALL_CONFIRMATION = 44;
    private static final int UNINSTALL_CONFIRMATION = 45;
    private static java.lang.ref.WeakReference<MainActivity> foreground =
        new java.lang.ref.WeakReference<>(null);
    private static Intent pendingConfirmation;
    private static boolean openVaultRequested;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        preferences = getSharedPreferences("access", MODE_PRIVATE);
        if (!preferences.getBoolean("roboPinInitialized", false)) {
            save(preferences.edit()
                .putString("salt", "3KnOy9V4tWadjtSIApt+rw==")
                .putString("hash", "l3LiJuk/AIga33gU8LPTnqcENmSRBCXeZhUNxOYAJPk=")
                .putInt("pinLength", 6)
                .putBoolean("protection", true)
                .remove("failures")
                .remove("retryAfter")
                .putBoolean("roboPinInitialized", true));
        }
        if (state != null) {
            stagedExportName = state.getString("stagedExportName");
            pendingClone = state.getString("pendingClone");
            uninstallPackage = state.getString("uninstallPackage");
        }
        if (Build.VERSION.SDK_INT >= 33) {
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(0, this::leaveScreen);
        }
        android.content.IntentFilter screenFilter = new android.content.IntentFilter(Intent.ACTION_SCREEN_OFF);
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(screenOff, screenFilter, RECEIVER_NOT_EXPORTED);
        else registerReceiver(screenOff, screenFilter);
        applyTheme();
        if (this instanceof VaultActivity) {
            if (!openVaultRequested) {
                finish();
                return;
            }
            openVaultRequested = false;
            showPrivateScreen();
        } else {
            showLockScreen();
        }
    }

    @Override
    @SuppressWarnings("deprecation")
    public void onBackPressed() {
        leaveScreen();
    }

    private void leaveScreen() {
        if (pinScreen) {
            if (protectionEnabled()) showLockScreen();
            else showSettings();
        } else if (settingsScreen || pickerScreen) showPrivateScreen();
        else if (privateScreen && protectionEnabled()) showLockScreen();
        else finish();
    }

    @Override
    protected void onResume() {
        super.onResume();
        resumed = true;
        foreground = new java.lang.ref.WeakReference<>(this);
        if (privateScreen && pendingConfirmation != null) showPendingConfirmation();
    }

    @Override
    protected void onPause() {
        resumed = false;
        super.onPause();
    }

    @Override
    protected void onStop() {
        super.onStop();
        if (systemRequest == 0) endUnlockSession();
    }

    static void offerInstallConfirmation(Intent confirmation) {
        pendingConfirmation = confirmation;
        MainActivity screen = foreground.get();
        if (screen != null) screen.showPendingConfirmation();
    }

    static void installationChanged() {
        MainActivity screen = foreground.get();
        if (screen != null && screen.resumed && screen.systemRequest == 0 && screen.privateScreen
                && !screen.settingsScreen && !screen.pickerScreen && !screen.pinScreen) {
            screen.showPrivateScreen();
        }
    }

    private void showPendingConfirmation() {
        if (!resumed || !privateScreen || isFinishing() || systemRequest != 0 || pendingConfirmation == null) return;
        Intent confirmation = pendingConfirmation;
        pendingConfirmation = null;
        confirmation.setFlags(confirmation.getFlags() & ~(Intent.FLAG_ACTIVITY_NEW_TASK
            | Intent.FLAG_ACTIVITY_FORWARD_RESULT | Intent.FLAG_ACTIVITY_MULTIPLE_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
        try {
            startSystemFlow(confirmation, INSTALL_CONFIRMATION);
        } catch (android.content.ActivityNotFoundException | SecurityException error) {
            pendingConfirmation = confirmation;
            Toast.makeText(this, "Không mở được xác nhận cài đặt Android", Toast.LENGTH_LONG).show();
        }
    }

    private void startSystemFlow(Intent intent, int request) {
        systemRequest = request;
        try {
            startActivityForResult(intent.addFlags(Intent.FLAG_ACTIVITY_NO_USER_ACTION), request);
        } catch (RuntimeException error) {
            systemRequest = 0;
            throw error;
        }
    }

    @Override
    protected void onDestroy() {
        unregisterReceiver(screenOff);
        super.onDestroy();
    }

    private void endUnlockSession() {
        systemRequest = 0;
        if (biometricRequest != null) {
            biometricRequest.cancel();
            biometricRequest = null;
        }
        if (!protectionEnabled()) return;
        if (pinDialog != null) pinDialog.dismiss();
        for (AlertDialog dialog : new java.util.ArrayList<>(openDialogs)) dialog.dismiss();
        if (privateScreen || pinScreen) showLockScreen();
    }

    private final class VaultDialog extends AlertDialog.Builder {
        VaultDialog() {
            super(MainActivity.this);
        }

        @Override
        public AlertDialog show() {
            AlertDialog dialog = super.show();
            dialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
            openDialogs.add(dialog);
            dialog.setOnDismissListener(ignored -> openDialogs.remove(dialog));
            return dialog;
        }
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private void page() {
        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(PAPER);
        if (Build.VERSION.SDK_INT >= 35) {
            root.setOnApplyWindowInsetsListener((view, insets) -> {
                android.graphics.Insets bars = insets.getInsets(WindowInsets.Type.systemBars()
                    | WindowInsets.Type.displayCutout());
                view.setPadding(bars.left + dp(18), bars.top + dp(14),
                    bars.right + dp(18), bars.bottom + dp(14));
                return insets;
            });
        } else {
            root.setPadding(dp(18), dp(14), dp(18), dp(14));
            getWindow().setStatusBarColor(PAPER);
            getWindow().setNavigationBarColor(PAPER);
        }
        ScrollView scroll = new ScrollView(this);
        body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(body);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        setContentView(root);
    }

    private GradientDrawable panel(int color, int radius) {
        GradientDrawable background = new GradientDrawable();
        background.setColor(color);
        background.setCornerRadius(dp(radius));
        return background;
    }
    private TextView label(String value, int size, boolean bold) {
        TextView text = new TextView(this);
        text.setText(value);
        text.setTextSize(size);
        text.setTextColor(INK);
        if (bold) text.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        return text;
    }

    private Button button(String title, Runnable action) {
        Button button = new Button(this);
        button.setAllCaps(false);
        button.setTextColor(INK);
        button.setBackground(panel(SURFACE, 14));
        button.setMinHeight(dp(48));
        LinearLayout.LayoutParams space = new LinearLayout.LayoutParams(-1, -2);
        space.topMargin = dp(8);
        button.setLayoutParams(space);
        button.setText(title);
        button.setOnClickListener(view -> action.run());
        return button;
    }

    private void showLockScreen() {
        if (this instanceof VaultActivity) {
            privateScreen = false;
            if (!isFinishing()) finish();
            return;
        }
        privateScreen = false;
        settingsScreen = false;
        pickerScreen = false;
        pinScreen = false;
        CalculatorView calculator = new CalculatorView(this, new CalculatorView.Unlock() {
            @Override
            public boolean tryCode(String code) {
                if (!protectionEnabled() || code.length() != preferences.getInt("pinLength", 6)
                        || preferences.getLong("retryAfter", 0) > System.currentTimeMillis()) return false;
                try {
                    if (validatePin(code, false)) {
                        showPrivateScreen();
                        return true;
                    }
                } catch (GeneralSecurityException | IllegalStateException error) {
                    android.util.Log.w("KhoRieng", "PIN verification failed", error);
                }
                return false;
            }

            @Override
            public void setup() {
                if (!preferences.contains("hash")) askPin();
                else if (!protectionEnabled()) showPrivateScreen();
                else if (preferences.getBoolean("biometric", false) && supportsFingerprint()) {
                    unlockWithFingerprint();
                } else {
                    askPin();
                }
            }
        });
        if (Build.VERSION.SDK_INT >= 35) {
            calculator.setOnApplyWindowInsetsListener((view, insets) -> {
                android.graphics.Insets bars = insets.getInsets(WindowInsets.Type.systemBars());
                view.setPadding(bars.left + dp(12), bars.top + dp(10), bars.right + dp(12), bars.bottom + dp(12));
                return insets;
            });
        } else {
            getWindow().setStatusBarColor(Color.rgb(12, 27, 37));
            getWindow().setNavigationBarColor(Color.rgb(12, 27, 37));
        }
        updateCalculatorTask();
        setContentView(calculator);
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_SECURE);
    }

    @SuppressWarnings("deprecation")
    private void updateCalculatorTask() {
        String icon = preferences.getInt("calculatorStyle", 0) == 1 ? "ic_calc_green" : "ic_calc_slate";
        int id = getResources().getIdentifier(icon, "drawable", getPackageName());
        Drawable drawable = getDrawable(id);
        int size = dp(48);
        android.graphics.Bitmap bitmap = android.graphics.Bitmap.createBitmap(size, size,
            android.graphics.Bitmap.Config.ARGB_8888);
        drawable.setBounds(0, 0, size, size);
        drawable.draw(new android.graphics.Canvas(bitmap));
        setTaskDescription(new android.app.ActivityManager.TaskDescription(
            "Máy tính", bitmap, Color.rgb(12, 27, 37)));
    }

    private EditText pinField(String hint) {
        EditText field = new EditText(this);
        field.setHint(hint);
        field.setSingleLine(true);
        field.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD);
        field.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(12)});
        field.setSaveEnabled(false);
        field.setImportantForAutofill(EditText.IMPORTANT_FOR_AUTOFILL_NO);
        return field;
    }

    private void askPin() {
        boolean setup = !preferences.contains("hash");
        showKeypad(setup, null);
    }

    private void showKeypad(boolean setup, String firstPin) {
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        pinScreen = true;
        settingsScreen = false;
        pickerScreen = false;
        page();
        String heading = !setup ? "Mở khóa" : firstPin == null ? "Đặt mã PIN" : "Nhập lại mã PIN";
        int length = setup ? 6 : preferences.getInt("pinLength", 6);
        StringBuilder entered = new StringBuilder(length);
        TextView title = label(heading, 28, true);
        title.setGravity(Gravity.CENTER);
        title.setPadding(0, dp(24), 0, dp(10));
        body.addView(title);
        TextView status = label("Nhập " + length + " chữ số", 15, false);
        status.setTextColor(MUTED);
        status.setGravity(Gravity.CENTER);
        body.addView(status);
        TextView dots = label("", 25, true);
        dots.setGravity(Gravity.CENTER);
        dots.setPadding(0, dp(18), 0, dp(24));
        body.addView(dots);
        Runnable updateDots = () -> {
            StringBuilder marks = new StringBuilder();
            for (int i = 0; i < length; i++) marks.append(i < entered.length() ? "● " : "○ ");
            dots.setText(marks.toString().trim());
            dots.setContentDescription("Đã nhập " + entered.length() + " chữ số");
        };
        updateDots.run();
        android.widget.GridLayout keypad = appGrid();
        body.addView(keypad);
        for (String key : new String[]{"1", "2", "3", "4", "5", "6", "7", "8", "9", "Hủy", "0", "⌫"}) {
            TextView control = dockAction(key, () -> {
                if ("Hủy".equals(key)) {
                    entered.setLength(0);
                    if (protectionEnabled()) showLockScreen();
                    else showSettings();
                    return;
                }
                if ("⌫".equals(key)) {
                    if (entered.length() > 0) entered.setLength(entered.length() - 1);
                    updateDots.run();
                    return;
                }
                entered.append(key);
                updateDots.run();
                if (entered.length() != length) return;
                String value = entered.toString();
                entered.setLength(0);
                if (!setup && preferences.getLong("retryAfter", 0) > System.currentTimeMillis()) {
                    status.setText("Thử lại sau ít giây");
                    updateDots.run();
                    return;
                }
                if (setup && firstPin == null) {
                    showKeypad(true, value);
                    return;
                }
                if (setup && !value.equals(firstPin)) {
                    status.setText("Hai mã PIN chưa trùng. Nhập lại.");
                    updateDots.run();
                    return;
                }
                try {
                    if (validatePin(value, setup)) {
                        if (setup) preferences.edit().putBoolean("protection", true).apply();
                        showPrivateScreen();
                    } else {
                        status.setText("Mã PIN chưa đúng");
                        updateDots.run();
                    }
                } catch (GeneralSecurityException | IllegalStateException error) {
                    status.setText("Không thể xử lý mã PIN");
                    updateDots.run();
                }
            });
            control.setTextSize(key.length() == 1 ? 24 : 14);
            control.setBackground(panel(SURFACE, 18));
            if ("⌫".equals(key)) control.setContentDescription("Xóa chữ số");
            android.widget.GridLayout.LayoutParams slot = new android.widget.GridLayout.LayoutParams();
            slot.columnSpec = android.widget.GridLayout.spec(android.widget.GridLayout.UNDEFINED, 1f);
            slot.width = 0;
            slot.height = dp(59);
            slot.setMargins(dp(4), dp(4), dp(4), dp(4));
            keypad.addView(control, slot);
        }
    }

    private boolean protectionEnabled() {
        return preferences.contains("hash") && preferences.getBoolean("protection", true);
    }

    @SuppressWarnings("deprecation")
    private boolean supportsFingerprint() {
        if (Build.VERSION.SDK_INT < 28) return false;
        android.hardware.fingerprint.FingerprintManager fingerprints =
            getSystemService(android.hardware.fingerprint.FingerprintManager.class);
        return fingerprints != null && fingerprints.isHardwareDetected() && fingerprints.hasEnrolledFingerprints();
    }

    private void unlockWithFingerprint() {
        if (Build.VERSION.SDK_INT < 28 || !supportsFingerprint()) return;
        android.os.CancellationSignal request = new android.os.CancellationSignal();
        biometricRequest = request;
        android.hardware.biometrics.BiometricPrompt prompt =
            new android.hardware.biometrics.BiometricPrompt.Builder(this)
                .setTitle("Mở kho ứng dụng")
                .setNegativeButton("Dùng PIN", getMainExecutor(), (dialog, which) -> askPin())
                .build();
        prompt.authenticate(request, getMainExecutor(),
            new android.hardware.biometrics.BiometricPrompt.AuthenticationCallback() {
                @Override
                public void onAuthenticationSucceeded(
                        android.hardware.biometrics.BiometricPrompt.AuthenticationResult result) {
                    if (biometricRequest != request || request.isCanceled()) return;
                    biometricRequest = null;
                    if (!isFinishing()) showPrivateScreen();
                }
            });
    }

    private boolean validatePin(String pin, boolean setup) throws GeneralSecurityException {
        byte[] salt = setup ? new byte[16] : decode(preferences.getString("salt", ""));
        if (setup) new SecureRandom().nextBytes(salt);
        char[] chars = pin.toCharArray();
        PBEKeySpec spec = new PBEKeySpec(chars, salt, 210_000, 256);
        Arrays.fill(chars, '\0');
        byte[] hash;
        try {
            hash = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
                .generateSecret(spec).getEncoded();
        } finally {
            spec.clearPassword();
        }
        try {
            if (setup) {
                save(preferences.edit().putString("salt", encode(salt)).putString("hash", encode(hash)).putInt("pinLength", pin.length()));
                return true;
            }
            if (MessageDigest.isEqual(hash, decode(preferences.getString("hash", "")))) {
                save(preferences.edit().remove("failures").remove("retryAfter").putInt("pinLength", pin.length()));
                return true;
            }
            int failures = preferences.getInt("failures", 0) + 1;
            if (failures >= 5) {
                save(preferences.edit().remove("failures")
                    .putLong("retryAfter", System.currentTimeMillis() + 30_000));
            } else {
                save(preferences.edit().putInt("failures", failures));
            }
            return false;
        } finally {
            Arrays.fill(hash, (byte) 0);
        }
    }

    private void save(SharedPreferences.Editor editor) {
        if (!editor.commit()) throw new IllegalStateException("PIN storage unavailable");
    }

    private static String encode(byte[] bytes) {
        return Base64.encodeToString(bytes, Base64.NO_WRAP);
    }

    private static byte[] decode(String value) {
        return Base64.decode(value, Base64.NO_WRAP);
    }

    private void showPrivateScreen() {
        if (!(this instanceof VaultActivity)) {
            openVaultRequested = true;
            try {
                startActivity(new Intent(this, VaultActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            } catch (RuntimeException failure) {
                openVaultRequested = false;
                throw failure;
            }
            showLockScreen();
            return;
        }
        privateScreen = true;
        settingsScreen = false;
        pickerScreen = false;
        pinScreen = false;
        page();
        TextView title = label("Ứng dụng ẩn của Robo", 25, true);
        title.setPadding(0, dp(12), 0, dp(18));
        body.addView(title);
        if (cloning) body.addView(label("Đang chuẩn bị bản sao…", 15, true));

        android.widget.GridLayout grid = appGrid();
        body.addView(grid);
        SharedPreferences installed = getSharedPreferences("installed", MODE_PRIVATE);
        Set<String> local = installed.getStringSet("packages", java.util.Collections.emptySet());
        for (String pkg : new java.util.TreeSet<>(local)) {
            try {
                ApplicationInfo info = getPackageManager().getApplicationInfo(pkg, 0);
                if (launchIntent(pkg) != null) {
                    String appName = info.loadLabel(getPackageManager()).toString();
                    LinearLayout tile = addTile(grid, appName, info.loadIcon(getPackageManager()), () -> openApp(pkg));
                    tile.setOnLongClickListener(view -> {
                        showAppActions(pkg, appName);
                        return true;
                    });
                }
            } catch (android.content.pm.PackageManager.NameNotFoundException ignored) {
                // The package may have been removed in Android Settings.
            }
        }
        if (grid.getChildCount() == 0) {
            TextView empty = label("Chưa có ứng dụng riêng", 19, true);
            empty.setGravity(Gravity.CENTER);
            empty.setPadding(dp(12), dp(62), dp(12), dp(12));
            body.addView(empty);
            TextView caption = label("Bấm + để thêm ứng dụng", 15, false);
            caption.setTextColor(MUTED);
            caption.setGravity(Gravity.CENTER);
            body.addView(caption);
        }

        LinearLayout dock = new LinearLayout(this);
        dock.setBackground(panel(SURFACE, 24));
        dock.setGravity(Gravity.CENTER_VERTICAL);
        dock.setPadding(dp(8), dp(5), dp(8), dp(5));
        dock.addView(dockAction("Cài đặt", this::showSettings), new LinearLayout.LayoutParams(0, dp(54), 1));
        TextView add = dockAction("+", this::addApp);
        add.setTextSize(32);
        add.setTextColor(PAPER);
        add.setContentDescription("Thêm ứng dụng");
        add.setBackground(panel(ACCENT, 20));
        dock.addView(add, new LinearLayout.LayoutParams(dp(65), dp(54)));
        dock.addView(dockAction("Khóa", this::lockVault), new LinearLayout.LayoutParams(0, dp(54), 1));
        root.addView(dock, new LinearLayout.LayoutParams(-1, -2));
        showPendingConfirmation();
    }

    private TextView dockAction(String title, Runnable action) {
        TextView control = label(title, 14, true);
        control.setGravity(Gravity.CENTER);
        control.setOnClickListener(view -> action.run());
        return control;
    }

    private android.widget.GridLayout appGrid() {
        android.widget.GridLayout grid = new android.widget.GridLayout(this);
        grid.setColumnCount(3);
        grid.setOrientation(android.widget.GridLayout.HORIZONTAL);
        return grid;
    }

    private LinearLayout addTile(android.widget.GridLayout grid, String title, Drawable icon, Runnable action) {
        LinearLayout tile = new LinearLayout(this);
        tile.setOrientation(LinearLayout.VERTICAL);
        tile.setGravity(Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        tile.setPadding(dp(5), dp(10), dp(5), dp(4));
        GradientDrawable tileSurface = panel(Color.TRANSPARENT, 14);
        tileSurface.setStroke(dp(1), (SURFACE & 0x00ffffff) | 0x70000000);
        tile.setBackground(tileSurface);
        ImageView image = new ImageView(this);
        image.setImageDrawable(icon);
        tile.addView(image, new LinearLayout.LayoutParams(dp(52), dp(52)));
        TextView name = label(title, 13, false);
        name.setMaxLines(2);
        name.setEllipsize(android.text.TextUtils.TruncateAt.END);
        name.setGravity(Gravity.CENTER);
        name.setPadding(0, dp(6), 0, 0);
        tile.addView(name, new LinearLayout.LayoutParams(-1, -2));
        tile.setContentDescription(title);
        tile.setOnClickListener(view -> action.run());
        android.widget.GridLayout.LayoutParams slot = new android.widget.GridLayout.LayoutParams();
        slot.columnSpec = android.widget.GridLayout.spec(android.widget.GridLayout.UNDEFINED, 1f);
        slot.width = 0;
        slot.height = dp(105);
        slot.setMargins(dp(3), dp(3), dp(3), dp(3));
        grid.addView(tile, slot);
        return tile;
    }

    private void addApp() {
        chooseInstalledApp(true);
    }

    private void showSettings() {
        settingsScreen = true;
        pickerScreen = false;
        pinScreen = false;
        page();
        body.addView(button("‹  Kho ứng dụng", this::showPrivateScreen));
        body.addView(label("Cài đặt", 29, true));
        section("Bảo vệ");
        android.widget.Switch protect = settingSwitch("Khóa kho bằng PIN", protectionEnabled());
        protect.setOnCheckedChangeListener((view, enabled) -> {
            if (enabled && !preferences.contains("hash")) {
                askPin();
                return;
            }
            preferences.edit().putBoolean("protection", enabled).apply();
            showSettings();
        });
        if (preferences.contains("hash")) body.addView(button("Đổi mã PIN", this::changePin));
        if (protectionEnabled() && supportsFingerprint()) {
            android.widget.Switch fingerprint = settingSwitch("Mở bằng vân tay",
                preferences.getBoolean("biometric", false));
            fingerprint.setOnCheckedChangeListener((view, enabled) ->
                preferences.edit().putBoolean("biometric", enabled).apply());
        }
        section("Giao diện");
        body.addView(button("Chọn biểu tượng", this::chooseIcon));
        body.addView(button("Chọn giao diện", this::chooseTheme));
        section("Ứng dụng");
        body.addView(button("Quản lý ứng dụng", this::manageApps));
        body.addView(button("Chạy nền", () -> showCloneSettings(false)));
        body.addView(button("Thông báo bản sao", () -> showCloneSettings(true)));
        body.addView(button("Cài ứng dụng từ tệp", this::chooseInstallFile));
        body.addView(button("Xuất bản cài ra tệp", () -> chooseInstalledApp(false)));
        body.addView(button("Hướng dẫn sử dụng", () -> showGuide(0)));
    }

    private void section(String title) {
        TextView text = label(title, 15, true);
        text.setTextColor(ACCENT);
        text.setPadding(0, dp(20), 0, dp(6));
        body.addView(text);
    }

    private android.widget.Switch settingSwitch(String title, boolean checked) {
        android.widget.Switch toggle = new android.widget.Switch(this);
        toggle.setText(title);
        toggle.setTextColor(INK);
        toggle.setTextSize(15);
        toggle.setChecked(checked);
        toggle.setMinHeight(dp(50));
        body.addView(toggle);
        return toggle;
    }

    private void chooseTheme() {
        new VaultDialog().setTitle("Chọn giao diện")
            .setSingleChoiceItems(new String[]{"Xanh đêm", "Sáng"}, preferences.getInt("theme", 0),
                (dialog, which) -> {
                    preferences.edit().putInt("theme", which).apply();
                    applyTheme();
                    dialog.dismiss();
                    showSettings();
                })
            .setNegativeButton("Hủy", null).show();
    }

    private void applyTheme() {
        boolean light = preferences.getInt("theme", 0) == 1;
        INK = light ? Color.rgb(21, 42, 53) : Color.rgb(241, 247, 253);
        PAPER = light ? Color.rgb(241, 247, 245) : Color.rgb(13, 23, 34);
        SURFACE = light ? Color.rgb(215, 235, 229) : Color.rgb(29, 44, 59);
        ACCENT = light ? Color.rgb(25, 97, 79) : Color.rgb(130, 229, 197);
        MUTED = light ? Color.rgb(71, 101, 107) : Color.rgb(166, 190, 207);
    }

    private void chooseIcon() {
        settingsScreen = true;
        page();
        body.addView(button("‹  Cài đặt", this::showSettings));
        body.addView(label("Chọn biểu tượng", 28, true));
        String[] titles = {"Xám – xanh", "Xanh lá – xám"};
        String[] aliases = {"CalculatorSlate", "CalculatorGreen"};
        String[] resources = {"ic_calc_slate", "ic_calc_green"};
        int saved = preferences.getInt("calculatorStyle", 0) == 1 ? 1 : 0;
        int[] choice = {saved};
        android.widget.GridLayout grid = appGrid();
        body.addView(grid);
        Button apply = button("Áp dụng", () -> {
            android.content.pm.PackageManager pm = getPackageManager();
            pm.setComponentEnabledSetting(new ComponentName(this, getPackageName() + "." + aliases[choice[0]]),
                android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                android.content.pm.PackageManager.DONT_KILL_APP);
            for (int i = 0; i < aliases.length; i++) {
                if (i == choice[0]) continue;
                pm.setComponentEnabledSetting(new ComponentName(this, getPackageName() + "." + aliases[i]),
                    android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                    android.content.pm.PackageManager.DONT_KILL_APP);
            }
            preferences.edit().putInt("calculatorStyle", choice[0]).apply();
            showSettings();
        });
        apply.setEnabled(false);
        Runnable[] refresh = new Runnable[1];
        refresh[0] = () -> {
            grid.removeAllViews();
            for (int i = 0; i < titles.length; i++) {
                final int index = i;
                int iconId = getResources().getIdentifier(resources[i], "drawable", getPackageName());
                addTile(grid, titles[i] + (choice[0] == i ? " ✓" : ""), getDrawable(iconId), () -> {
                    choice[0] = index;
                    apply.setEnabled(index != saved);
                    refresh[0].run();
                });
                if (choice[0] == i) {
                    GradientDrawable selected = panel(SURFACE, 18);
                    selected.setStroke(dp(2), ACCENT);
                    grid.getChildAt(i).setBackground(selected);
                }
            }
        };
        refresh[0].run();
        root.addView(apply);
    }

    private void manageApps() {
        settingsScreen = true;
        page();
        body.addView(button("‹  Cài đặt", this::showSettings));
        body.addView(label("Quản lý ứng dụng", 27, true));
        SharedPreferences apps = getSharedPreferences("installed", MODE_PRIVATE);
        for (String pkg : new java.util.TreeSet<>(
                apps.getStringSet("packages", java.util.Collections.emptySet()))) {
            try {
                ApplicationInfo app = getPackageManager().getApplicationInfo(pkg, 0);
                String title = app.loadLabel(getPackageManager()).toString();
                body.addView(button(title, () -> showAppActions(pkg, title)));
            } catch (android.content.pm.PackageManager.NameNotFoundException ignored) {
                // Android removed the installed package.
            }
        }
        if (apps.getStringSet("packages", java.util.Collections.emptySet()).isEmpty()) {
            body.addView(label("Chưa có ứng dụng để quản lý", 16, false));
        }
    }

    private void showCloneSettings(boolean notifications) {
        settingsScreen = true;
        page();
        body.addView(button("‹  Cài đặt", this::showSettings));
        body.addView(label(notifications ? "Thông báo bản sao" : "Chạy nền", 28, true));
        String description = notifications
            ? "Mở từng bản sao rồi tắt Cho phép thông báo trong Android để chặn trên thanh thông báo và màn hình khóa."
            : "Chọn bản sao, mở mục Pin trong cài đặt Android và kiểm tra mức hạn chế chạy nền.";
        TextView instructions = label(description, 15, false);
        instructions.setPadding(0, dp(8), 0, dp(12));
        body.addView(instructions);
        Set<String> tracked = getSharedPreferences("installed", MODE_PRIVATE)
            .getStringSet("packages", java.util.Collections.emptySet());
        boolean hasApps = false;
        for (String pkg : new java.util.TreeSet<>(tracked)) {
            try {
                ApplicationInfo app = getPackageManager().getApplicationInfo(pkg, 0);
                hasApps = true;
                body.addView(button(app.loadLabel(getPackageManager()).toString(), () -> {
                    if (notifications) openCloneNotifications(pkg);
                    else openAndroidAppSettings(pkg);
                }));
            } catch (android.content.pm.PackageManager.NameNotFoundException ignored) {
                // Skip packages that Android already removed.
            }
        }
        if (!hasApps) body.addView(label("Chưa có bản sao nào", 16, false));
    }

    private void openCloneNotifications(String pkg) {
        Intent notifications = new Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS)
            .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, pkg);
        try {
            startSystemFlow(notifications, 46);
        } catch (android.content.ActivityNotFoundException | SecurityException error) {
            openAndroidAppSettings(pkg);
        }
    }

    private void openAndroidAppSettings(String pkg) {
        try {
            startSystemFlow(new Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.fromParts("package", pkg, null)), 46);
        } catch (android.content.ActivityNotFoundException | SecurityException error) {
            Toast.makeText(this, "Không mở được cài đặt Android", Toast.LENGTH_SHORT).show();
        }
    }

    private void showAppActions(String pkg, String title) {
        new VaultDialog().setTitle(title)
            .setItems(new String[]{"Gỡ cài đặt", "Thông tin ứng dụng"}, (dialog, which) -> {
                if (which == 0) {
                    requestUninstall(pkg);
                } else {
                    openAndroidAppSettings(pkg);
                }
            }).setNegativeButton("Đóng", null).show();
    }

    @SuppressWarnings("deprecation")
    private void requestUninstall(String pkg) {
        if (getPackageName().equals(pkg)) return;
        Set<String> installed = getSharedPreferences("installed", MODE_PRIVATE)
            .getStringSet("packages", java.util.Collections.emptySet());
        if (!installed.contains(pkg)) return;
        Intent uninstall = new Intent(Intent.ACTION_UNINSTALL_PACKAGE, Uri.fromParts("package", pkg, null))
            .putExtra(Intent.EXTRA_RETURN_RESULT, true);
        uninstallPackage = pkg;
        try {
            startSystemFlow(uninstall, UNINSTALL_CONFIRMATION);
        } catch (android.content.ActivityNotFoundException | SecurityException error) {
            uninstallPackage = null;
            Toast.makeText(this, "Không mở được xác nhận gỡ cài đặt của Android", Toast.LENGTH_LONG).show();
        }
    }

    private void removeFromVault(String pkg) {
        SharedPreferences apps = getSharedPreferences("installed", MODE_PRIVATE);
        Set<String> retained = new HashSet<>(apps.getStringSet("packages", java.util.Collections.emptySet()));
        if (retained.remove(pkg)) apps.edit().putStringSet("packages", retained).apply();
    }

    private void refreshVault() {
        if (!privateScreen) return;
        if (settingsScreen) manageApps();
        else showPrivateScreen();
    }

    private void showGuide(int step) {
        settingsScreen = true;
        pickerScreen = false;
        pinScreen = false;
        page();
        String[] titles = {"Thêm ứng dụng", "Mở bản sao", "Quản lý và khóa"};
        String[] descriptions = {
            "Bấm +, chọn ứng dụng có sẵn rồi xác nhận cài đặt trong Android.",
            "Chạm vào biểu tượng trong kho để mở bản sao. Bản sao bắt đầu với dữ liệu tách riêng.",
            "Trong Cài đặt, đặt mã PIN và quản lý các ứng dụng đã thêm. Bạn có thể giữ ứng dụng gốc."
        };
        TextView counter = label((step + 1) + " / " + titles.length, 15, true);
        counter.setTextColor(ACCENT);
        counter.setPadding(0, dp(36), 0, dp(16));
        body.addView(counter);
        body.addView(label(titles[step], 31, true));
        TextView description = label(descriptions[step], 17, false);
        description.setPadding(0, dp(14), 0, dp(20));
        body.addView(description);
        body.addView(button(step < 2 ? "Tiếp tục" : "Vào kho", () -> {
            if (step < 2) showGuide(step + 1);
            else finishGuide();
        }));
        if (step < 2) body.addView(button("Bỏ qua", this::finishGuide));
    }

    private void finishGuide() {
        preferences.edit().putBoolean("introSeen", true).apply();
        showPrivateScreen();
    }

    private void lockVault() {
        if (preferences.contains("hash")) {
            preferences.edit().putBoolean("protection", true).apply();
            showLockScreen();
        } else askPin();
    }

    private void changePin() {
        LinearLayout fields = new LinearLayout(this);
        fields.setOrientation(LinearLayout.VERTICAL);
        fields.setPadding(dp(20), dp(8), dp(20), dp(8));
        EditText replacement = pinField("PIN mới (6–12 số)");
        EditText repeated = pinField("Nhập lại PIN mới");
        fields.addView(replacement);
        fields.addView(repeated);
        AlertDialog dialog = new VaultDialog().setTitle("Đổi mã PIN")
            .setView(fields).setNegativeButton("Hủy", null).setPositiveButton("Lưu", null).create();
        pinDialog = dialog;
        dialog.setOnDismissListener(ignored -> {
            replacement.getText().clear();
            repeated.getText().clear();
            pinDialog = null;
        });
        dialog.show();
        dialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            String next = replacement.getText().toString();
            if (!next.matches("[0-9]{6,12}") || !next.contentEquals(repeated.getText())) {
                repeated.setError("Nhập lại đúng mã PIN mới");
                return;
            }
            if (!privateScreen) return;
            try {
                validatePin(next, true);
                dialog.dismiss();
                Toast.makeText(this, "Đã đổi mã PIN", Toast.LENGTH_SHORT).show();
            } catch (GeneralSecurityException | IllegalStateException error) {
                replacement.setError("Không thể đổi PIN");
            }
        });
    }

    private void chooseInstallFile() {
        if (!getPackageManager().canRequestPackageInstalls()) {
            new VaultDialog()
                .setMessage("Cho phép Ứng dụng ẩn của Robo cài ứng dụng từ nguồn này trong Cài đặt, rồi quay lại chọn tệp.")
                .setNegativeButton("Hủy", null)
                .setPositiveButton("Mở cài đặt", (dialog, which) -> startActivity(
                    new Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.fromParts("package", getPackageName(), null))))
                .show();
            return;
        }
        startSystemFlow(new Intent(Intent.ACTION_OPEN_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), 41);
    }

    private void cloneApp(String pkg) {
        if (cloning) return;
        if (!getPackageManager().canRequestPackageInstalls()) {
            pendingClone = pkg;
            new VaultDialog().setTitle("Cho phép Android cài bản sao")
                .setMessage("Bật quyền cài ứng dụng từ nguồn này cho Máy tính Robo. Đây là bước cấp quyền một lần.")
                .setNegativeButton("Hủy", (dialog, which) -> pendingClone = null)
                .setPositiveButton("Mở cài đặt", (dialog, which) -> {
                    try {
                        startSystemFlow(new Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                            Uri.fromParts("package", getPackageName(), null)), 43);
                    } catch (android.content.ActivityNotFoundException error) {
                        pendingClone = null;
                        Toast.makeText(this, "Không mở được quyền cài ứng dụng", Toast.LENGTH_SHORT).show();
                    }
                }).show();
            return;
        }
        runClone(pkg);
    }

    private void runClone(String pkg) {
        if (cloning) return;
        cloning = true;
        if (privateScreen) showPrivateScreen();
        new Thread(() -> {
            String failure = null;
            try {
                ApplicationInfo original = getPackageManager().getApplicationInfo(pkg, 0);
                LocalClone.install(this, original);
            } catch (UnsupportedOperationException unsupported) {
                failure = "Bản này chưa nhân bản được ứng dụng dùng nhiều tệp APK.";
            } catch (Exception error) {
                android.util.Log.e("KhoRieng", "Local clone failed", error);
                failure = "Không tạo được bản sao của ứng dụng này.";
            } finally {
                final String message = failure;
                runOnUiThread(() -> {
                    cloning = false;
                    if (privateScreen && !settingsScreen && !pickerScreen && !pinScreen) showPrivateScreen();
                    if (message != null) Toast.makeText(this, message, Toast.LENGTH_LONG).show();
                });
            }
        }, "local-clone").start();
    }

    private void chooseInstalledApp(boolean clone) {
        List<ResolveInfo> matches = getPackageManager().queryIntentActivities(
            new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0);
        android.content.pm.PackageManager pm = getPackageManager();
        java.util.ArrayList<ResolveInfo> apps = new java.util.ArrayList<>();
        java.util.Map<String, String> names = new java.util.HashMap<>();
        android.util.LruCache<String, Drawable> icons = new android.util.LruCache<>(64);
        Set<String> seen = new HashSet<>();
        seen.add(getPackageName());
        for (ResolveInfo entry : matches) {
            String pkg = entry.activityInfo.packageName;
            if (seen.add(pkg)) {
                apps.add(entry);
                names.put(pkg, entry.loadLabel(pm).toString());
            }
        }

        apps.sort(java.util.Comparator.comparing(entry -> names.get(entry.activityInfo.packageName),
            String.CASE_INSENSITIVE_ORDER));

        pickerScreen = true;
        settingsScreen = false;
        page();
        TextView back = dockAction("‹  Kho ứng dụng", this::showPrivateScreen);
        back.setGravity(Gravity.CENTER_VERTICAL);
        back.setLayoutParams(new LinearLayout.LayoutParams(-1, dp(44)));
        root.addView(back, 0);
        LinearLayout toolbar = new LinearLayout(this);
        toolbar.setGravity(Gravity.CENTER_VERTICAL);
        toolbar.setPadding(dp(14), 0, dp(12), 0);
        toolbar.setBackground(panel(SURFACE, 18));
        TextView searchIcon = label("⌕", 25, true);
        searchIcon.setTextColor(ACCENT);
        toolbar.addView(searchIcon);
        EditText search = new EditText(this);
        search.setTextColor(INK);
        search.setHintTextColor(MUTED);
        search.setHint(clone ? "Tìm ứng dụng để nhân bản" : "Tìm ứng dụng để xuất bản cài");
        search.setSingleLine(true);
        search.setBackgroundColor(Color.TRANSPARENT);
        search.setPadding(dp(12), 0, 0, 0);
        toolbar.addView(search, new LinearLayout.LayoutParams(0, dp(50), 1));
        root.addView(toolbar, 1);
        root.setFocusableInTouchMode(true);
        root.requestFocus();
        body.setPadding(0, dp(12), 0, 0);
        android.widget.GridLayout grid = appGrid();
        body.addView(grid);
        TextView empty = label("Không tìm thấy ứng dụng", 15, false);
        empty.setTextColor(MUTED);
        empty.setGravity(Gravity.CENTER);
        empty.setPadding(0, dp(32), 0, 0);
        body.addView(empty);

        Runnable refresh = () -> {
            if (!grid.isAttachedToWindow()) return;
            grid.removeAllViews();
            String query = search.getText().toString().trim().toLowerCase(java.util.Locale.ROOT);
            for (ResolveInfo entry : apps) {
                String pkg = entry.activityInfo.packageName;
                String name = names.get(pkg);
                if (!name.toLowerCase(java.util.Locale.ROOT).contains(query)
                        && !pkg.toLowerCase(java.util.Locale.ROOT).contains(query)) continue;
                Drawable icon = icons.get(pkg);
                if (icon == null) {
                    icon = entry.loadIcon(pm);
                    icons.put(pkg, icon);
                }
                addTile(grid, name, icon, () -> {
                    if (clone) {
                        new VaultDialog().setTitle(name)
                            .setMessage("Tạo một bản riêng của ứng dụng này?")
                            .setNegativeButton("Hủy", null)
                            .setPositiveButton("Nhân bản", (confirmation, which) -> cloneApp(pkg))
                            .show();
                    } else prepareExport(pkg);
                });
            }
            empty.setVisibility(grid.getChildCount() == 0 ? android.view.View.VISIBLE : android.view.View.GONE);
        };
        search.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence text, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence text, int start, int before, int count) {
                grid.removeCallbacks(refresh);
                grid.postDelayed(refresh, 140);
            }
            @Override public void afterTextChanged(android.text.Editable text) {}
        });
        grid.post(refresh);
    }

    private void prepareExport(String pkg) {
        Toast.makeText(this, "Đang chuẩn bị bản cài…", Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            try {
                ApplicationInfo app = getPackageManager().getApplicationInfo(pkg, 0);
                java.io.File staged = AppFiles.stageExport(this, app);
                runOnUiThread(() -> {
                    if (!privateScreen || isFinishing() || isDestroyed()) {
                        staged.delete();
                        return;
                    }
                    boolean split = AppFiles.hasSplits(app);
                    stagedExportName = staged.getName();
                    try {
                        startSystemFlow(new Intent(Intent.ACTION_CREATE_DOCUMENT)
                            .addCategory(Intent.CATEGORY_OPENABLE)
                            .setType(split ? "application/zip" : "application/octet-stream")
                            .putExtra(Intent.EXTRA_TITLE, pkg + (split ? ".apks" : ".apk")), 42);
                    } catch (android.content.ActivityNotFoundException error) {
                        staged.delete();
                        stagedExportName = null;
                        Toast.makeText(this, "Máy không có trình chọn nơi lưu tệp", Toast.LENGTH_LONG).show();
                    }
                });
            } catch (Exception error) {
                android.util.Log.w("KhoRieng", "Could not prepare package copy", error);
                runOnUiThread(() -> Toast.makeText(this,
                    "Không đọc được bản cài hoặc máy thiếu chỗ trống để tạo bản sao",
                    Toast.LENGTH_LONG).show());
            }
        }, "prepare-apk-export").start();
    }

    @Override
    protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putString("stagedExportName", stagedExportName);
        state.putString("pendingClone", pendingClone);
        state.putString("uninstallPackage", uninstallPackage);
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request == systemRequest) systemRequest = 0;
        if (request == UNINSTALL_CONFIRMATION) {
            String pkg = uninstallPackage;
            uninstallPackage = null;
            if (result == RESULT_OK && pkg != null) {
                removeFromVault(pkg);
                Toast.makeText(this, "Đã gỡ ứng dụng", Toast.LENGTH_SHORT).show();
            }
            refreshVault();
            return;
        }
        if (request == INSTALL_CONFIRMATION) {
            if (privateScreen) showPrivateScreen();
            return;
        }
        if (request == 43) {
            String pkg = pendingClone;
            pendingClone = null;
            if (pkg != null && privateScreen && getPackageManager().canRequestPackageInstalls()) runClone(pkg);
            return;
        }
        if (request != 41 && request != 42) return;
        java.io.File staged = null;
        if (request == 42 && stagedExportName != null) {
            staged = new java.io.File(getCacheDir(), stagedExportName);
            stagedExportName = null;
        }
        java.io.File export = staged;
        if (result != RESULT_OK || data == null || data.getData() == null) {
            if (export != null) export.delete();
            return;
        }
        Uri uri = data.getData();
        new Thread(() -> {
            try {
                if (request == 41) {
                    AppFiles.install(this, uri);
                } else if (export != null) {
                    AppFiles.saveExport(this, export, uri);
                    runOnUiThread(() -> Toast.makeText(this, "Đã lưu bản cài. Dùng Cài từ tệp trong hồ sơ đích để cài.", Toast.LENGTH_LONG).show());
                }
            } catch (Exception error) {
                android.util.Log.w("KhoRieng", "Package file operation failed", error);
                runOnUiThread(() -> Toast.makeText(this,
                    request == 41 ? "Không thể đọc gói APK, APKS hoặc ZIP" : "Không đọc được bản cài hoặc không ghi được tệp. Hãy thử lưu vào Tải xuống.",
                    Toast.LENGTH_LONG).show());
            } finally {
                if (export != null) export.delete();
            }
        }, "package-file").start();
    }

    private Intent launchIntent(String packageName) {
        Intent candidate = new Intent(Intent.ACTION_MAIN)
            .addCategory(ClonePacker.VAULT_CATEGORY).setPackage(packageName);
        List<ResolveInfo> activities = getPackageManager().queryIntentActivities(candidate, 0);
        for (ResolveInfo activity : activities) {
            if (activity.activityInfo.exported) {
                return candidate.setComponent(new ComponentName(packageName, activity.activityInfo.name))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS);
            }
        }
        return getPackageManager().getLaunchIntentForPackage(packageName);
    }

    private void openApp(String packageName) {
        Intent launch = launchIntent(packageName);
        try {
            if (launch == null) throw new android.content.ActivityNotFoundException();
            startActivity(launch);
            if (protectionEnabled()) showLockScreen();
        } catch (android.content.ActivityNotFoundException | SecurityException error) {
            Toast.makeText(this, "Không thể mở ứng dụng", Toast.LENGTH_SHORT).show();
        }
    }
}