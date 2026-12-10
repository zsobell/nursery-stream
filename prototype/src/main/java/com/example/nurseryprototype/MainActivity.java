package com.example.nurseryprototype;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.content.res.ColorStateList;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.IBinder;
import android.provider.Settings;
import android.text.InputType;
import android.view.Gravity;
import android.view.DisplayCutout;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;
import android.view.WindowManager;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Switch;
import android.widget.ScrollView;
import android.widget.Toast;
import android.window.OnBackInvokedCallback;
import android.window.OnBackInvokedDispatcher;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Arrays;
import java.util.Map;
import java.util.function.Consumer;
import javax.crypto.BadPaddingException;
public final class MainActivity extends Activity {
    private static final String PREFS = "nursery";
    private static final String URL = "stream_url";
    private static final String AUTO_PLAY = "auto_play";
    private static final int EXPORT_SETTINGS = 43;
    private static final int IMPORT_SETTINGS = 44;
    private static final String PENDING_BACKUP = "pending_encrypted_backup";
    private static final int SHEET = 0xff151d25;
    private static final int CARD = 0xff202b35;
    private static final int FIELD = 0xff121b23;
    private static final int TEXT = 0xfff1f5f7;
    private static final int SECONDARY_TEXT = 0xffaebdca;
    private static final int ACCENT = 0xffb4ead5;

    private PlaybackService service;
    private boolean bound;
    private boolean autoStartAttempted;
    private StreamVideoView video;
    private FrameLayout viewport;
    private View gestureLayer;
    private ImageButton talkButton;
    private Button menuButton;
    private AlertDialog settingsDialog;
    private AlertDialog cameraPicker;
    private TextView connectionBadge;
    private TextView roomReadings;
    private View settingsScrim;
    private ScrollView settingsPanel;
    private OnBackInvokedCallback settingsBackCallback;
    private EditText urlInput;
    private Switch lockedAudio;
    private byte[] pendingEncryptedBackup;
    private boolean backupBusy;
    private boolean resumed;
    private Runnable pendingBackupResult;
    private TextView status;
    private TextView playbackProblem;
    private TextView talkStatus;
    private final Talkback talkback = new Talkback();
    private final RoomSensors roomSensors = new RoomSensors();
    private boolean talking;
    private PlaybackService.Connection streamState = PlaybackService.Connection.STOPPED;
    private ScaleGestureDetector scaleDetector;
    private float scale = 1f;
    private float offsetX;
    private float offsetY;
    private float lastX;
    private float lastY;
    private final PlaybackService.StatusListener statusListener = this::showStreamStatus;

    private final ServiceConnection connection = new ServiceConnection() {
        @Override
        public void onServiceConnected(ComponentName name, IBinder binder) {
            service = ((PlaybackService.LocalBinder) binder).service();
            service.addStatusListener(statusListener);
            service.attachVideo(video);
            String saved = preferences().getString(URL, "");
            if (!autoStartAttempted && !saved.isEmpty()
                    && preferences().getBoolean(AUTO_PLAY, true)
                    && !service.isPlayingRequested()) {
                autoStartAttempted = true;
                launchPlayback(saved);
            }
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            service = null;
            showStreamStatus(PlaybackService.Connection.OFFLINE,
                    "Player disconnected. Open Settings and tap Play to reconnect.");
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (savedInstanceState != null) pendingEncryptedBackup = savedInstanceState.getByteArray(PENDING_BACKUP);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        getWindow().setStatusBarColor(Color.BLACK);
        getWindow().setNavigationBarColor(Color.BLACK);

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);
        viewport = new FrameLayout(this);
        viewport.setBackgroundColor(Color.BLACK);
        viewport.setClipChildren(true);
        root.addView(viewport, new FrameLayout.LayoutParams(-1, -1));

        video = new StreamVideoView(this);
        viewport.addView(video, new FrameLayout.LayoutParams(-1, -1));

        scaleDetector = new ScaleGestureDetector(this, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override
            public boolean onScale(ScaleGestureDetector detector) {
                scale = Math.max(1f, Math.min(4f, scale * detector.getScaleFactor()));
                clampAndApplyZoom();
                return true;
            }
        });
        gestureLayer = new View(this);
        gestureLayer.setOnTouchListener((view, event) -> handleGesture(event));
        viewport.addView(gestureLayer, new FrameLayout.LayoutParams(-1, -1));

        playbackProblem = new TextView(this);
        playbackProblem.setTextColor(Color.WHITE);
        playbackProblem.setBackground(panelBackground(0xf01c2228, 14));
        playbackProblem.setPadding(dp(16), dp(12), dp(16), dp(12));
        playbackProblem.setGravity(Gravity.CENTER);
        playbackProblem.setMaxWidth(dp(360));
        playbackProblem.setVisibility(View.GONE);
        root.addView(playbackProblem, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));

        LinearLayout header = new LinearLayout(this);
        header.setGravity(Gravity.CENTER_VERTICAL);
        connectionBadge = new TextView(this);
        connectionBadge.setTypeface(null, Typeface.BOLD);
        connectionBadge.setPadding(dp(11), dp(6), dp(11), dp(6));
        connectionBadge.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        header.addView(connectionBadge);
        roomReadings = new TextView(this);
        roomReadings.setTextColor(0xffe1e9ee);
        roomReadings.setPadding(dp(11), dp(6), dp(11), dp(6));
        roomReadings.setBackground(panelBackground(0xe61c2228, 14));
        roomReadings.setVisibility(View.GONE);
        LinearLayout.LayoutParams readingParams = new LinearLayout.LayoutParams(-2, -2);
        readingParams.setMarginStart(dp(8));
        header.addView(roomReadings, readingParams);
        FrameLayout.LayoutParams headerParams = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.START);
        root.addView(header, headerParams);

        talkStatus = new TextView(this);
        talkStatus.setTextColor(Color.WHITE);
        talkStatus.setGravity(Gravity.CENTER);
        talkStatus.setPadding(dp(12), dp(6), dp(12), dp(6));
        talkStatus.setBackground(panelBackground(0xf01c2228, 12));
        talkStatus.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        talkStatus.setVisibility(View.GONE);
        talkStatus.setMaxWidth(dp(260));
        FrameLayout.LayoutParams talkStatusParams = new FrameLayout.LayoutParams(-2, -2,
                Gravity.BOTTOM | Gravity.RIGHT);
        root.addView(talkStatus, talkStatusParams);

        talkButton = new ImageButton(this);
        talkButton.setContentDescription("Hold to talk");
        talkButton.setImageResource(R.drawable.talk_mic);
        talkButton.setScaleType(ImageView.ScaleType.CENTER);
        talkButton.setPadding(0, 0, 0, 0);
        talkButton.setBackground(buttonBackground(0xffa9232e, 10));
        talkButton.setOnTouchListener((view, event) -> handleTalkGesture(event));
        talkButton.setOnKeyListener((view, keyCode, event) -> handleTalkKey(keyCode, event));
        talkButton.setOnClickListener(v -> {
            if (streamState == PlaybackService.Connection.LIVE) showTalkStatus("Press and hold to speak.");
        });
        FrameLayout.LayoutParams talkParams = new FrameLayout.LayoutParams(dp(52), dp(52),
                Gravity.BOTTOM | Gravity.RIGHT);
        root.addView(talkButton, talkParams);

        menuButton = new Button(this);
        menuButton.setText("Settings");
        menuButton.setTextColor(Color.WHITE);
        menuButton.setAllCaps(false);
        menuButton.setTextSize(15);
        menuButton.setPadding(dp(14), 0, dp(14), 0);
        menuButton.setBackground(buttonBackground(0xff292f36, 14));
        menuButton.setOnClickListener(v -> setSettingsOpen(true));
        FrameLayout.LayoutParams settingsParams = new FrameLayout.LayoutParams(-2, dp(52),
                Gravity.BOTTOM | Gravity.LEFT);
        root.addView(menuButton, settingsParams);

        settingsScrim = new View(this);
        settingsScrim.setBackgroundColor(0x99090d12);
        settingsScrim.setOnClickListener(v -> closeMenu());
        settingsScrim.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        settingsScrim.setVisibility(View.GONE);
        root.addView(settingsScrim, new FrameLayout.LayoutParams(-1, -1));

        settingsPanel = buildSettingsPanel();
        settingsPanel.setVisibility(View.GONE);
        FrameLayout.LayoutParams panelParams = new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM);
        root.addView(settingsPanel, panelParams);
        if (Build.VERSION.SDK_INT >= 33) settingsBackCallback = this::closeMenu;

        setContentView(root);
        root.setOnApplyWindowInsetsListener((view, insets) -> {
            int left = insets.getSystemWindowInsetLeft();
            int top = insets.getSystemWindowInsetTop();
            int right = insets.getSystemWindowInsetRight();
            int bottom = insets.getSystemWindowInsetBottom();
            DisplayCutout cutout = insets.getDisplayCutout();
            if (cutout != null) {
                left = Math.max(left, cutout.getSafeInsetLeft());
                top = Math.max(top, cutout.getSafeInsetTop());
                right = Math.max(right, cutout.getSafeInsetRight());
                bottom = Math.max(bottom, cutout.getSafeInsetBottom());
            }
            headerParams.setMargins(left + dp(12), top + dp(10), right + dp(12), 0);
            talkParams.setMargins(0, 0, right + dp(12), bottom + dp(12));
            talkStatusParams.setMargins(left + dp(12), 0, right + dp(12), bottom + dp(72));
            settingsParams.setMargins(left + dp(12), 0, 0, bottom + dp(12));
            panelParams.setMargins(left, top + dp(12), right, bottom);
            header.setLayoutParams(headerParams);
            talkButton.setLayoutParams(talkParams);
            talkStatus.setLayoutParams(talkStatusParams);
            menuButton.setLayoutParams(settingsParams);
            settingsPanel.setLayoutParams(panelParams);
            return insets;
        });
        applyOrientationUi();
        setSettingsOpen(!isLandscape() && preferences().getString(URL, "").isEmpty());
        showStreamStatus(PlaybackService.Connection.STOPPED, "");
    }

    private ScrollView buildSettingsPanel() {
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(20), dp(15), dp(20), dp(20));
        content.setFocusableInTouchMode(true);

        LinearLayout heading = new LinearLayout(this);
        heading.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = new TextView(this);
        title.setText("Settings");
        title.setTextSize(28);
        title.setTypeface(null, Typeface.BOLD);
        title.setTextColor(TEXT);
        title.setAccessibilityHeading(true);
        heading.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        Button close = sheetButton("×", TEXT, CARD);
        close.setTextSize(24);
        close.setContentDescription("Close settings");
        close.setOnClickListener(v -> closeMenu());
        heading.addView(close, new LinearLayout.LayoutParams(dp(48), dp(48)));
        content.addView(heading);

        LinearLayout camera = new LinearLayout(this);
        camera.setOrientation(LinearLayout.VERTICAL);
        camera.setPadding(dp(14), dp(14), dp(14), dp(14));
        camera.setBackground(panelBackground(CARD, 18));
        LinearLayout.LayoutParams cameraParams = new LinearLayout.LayoutParams(-1, -2);
        cameraParams.topMargin = dp(12);
        content.addView(camera, cameraParams);

        TextView cameraLabel = new TextView(this);
        cameraLabel.setText("Camera stream");
        cameraLabel.setTextSize(15);
        cameraLabel.setTypeface(null, Typeface.BOLD);
        cameraLabel.setTextColor(TEXT);
        camera.addView(cameraLabel);

        urlInput = new EditText(this);
        urlInput.setId(View.generateViewId());
        cameraLabel.setLabelFor(urlInput.getId());
        urlInput.setSingleLine(true);
        urlInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        urlInput.setTextSize(14);
        urlInput.setTextColor(TEXT);
        urlInput.setHintTextColor(SECONDARY_TEXT);
        urlInput.setHint("rtsps://cloud-key:7441/…");
        urlInput.setText(preferences().getString(URL, ""));
        urlInput.setPadding(dp(12), dp(10), dp(12), dp(10));
        urlInput.setMinHeight(dp(48));
        urlInput.setBackground(panelBackground(FIELD, 10));
        LinearLayout.LayoutParams inputParams = new LinearLayout.LayoutParams(-1, -2);
        inputParams.topMargin = dp(8);
        camera.addView(urlInput, inputParams);

        status = new TextView(this);
        status.setTextSize(13);
        status.setTextColor(SECONDARY_TEXT);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        status.setPadding(dp(2), dp(8), dp(2), dp(10));
        camera.addView(status);

        LinearLayout actions = new LinearLayout(this);
        Button play = sheetButton("Play", FIELD, ACCENT);
        play.setOnClickListener(v -> playFromInput());
        actions.addView(play, new LinearLayout.LayoutParams(0, dp(48), 1));
        Button stop = sheetButton("Stop", TEXT, FIELD);
        stop.setOnClickListener(v -> stopPlayback());
        LinearLayout.LayoutParams stopParams = new LinearLayout.LayoutParams(0, dp(48), 1);
        stopParams.setMarginStart(dp(8));
        actions.addView(stop, stopParams);
        camera.addView(actions);

        LinearLayout preferencesCard = new LinearLayout(this);
        preferencesCard.setOrientation(LinearLayout.VERTICAL);
        preferencesCard.setPadding(dp(8), dp(3), dp(8), dp(3));
        preferencesCard.setBackground(panelBackground(CARD, 18));
        LinearLayout.LayoutParams preferencesParams = new LinearLayout.LayoutParams(-1, -2);
        preferencesParams.topMargin = dp(12);
        content.addView(preferencesCard, preferencesParams);

        lockedAudio = new Switch(this);
        lockedAudio.setText("Play audio while locked");
        lockedAudio.setTextSize(15);
        lockedAudio.setTextColor(TEXT);
        lockedAudio.setGravity(Gravity.CENTER_VERTICAL);
        lockedAudio.setPadding(dp(10), dp(8), dp(10), dp(8));
        lockedAudio.setMinHeight(dp(52));
        int[][] switchStates = {{android.R.attr.state_checked}, {}};
        lockedAudio.setThumbTintList(new ColorStateList(switchStates, new int[]{ACCENT, SECONDARY_TEXT}));
        lockedAudio.setTrackTintList(new ColorStateList(switchStates, new int[]{0xff518e78, 0xff4d5f6e}));
        lockedAudio.setChecked(preferences().getBoolean(PlaybackService.LOCKED_AUDIO, true));
        lockedAudio.setOnCheckedChangeListener((button, enabled) -> {
            preferences().edit().putBoolean(PlaybackService.LOCKED_AUDIO, enabled).apply();
            if (service != null) service.updateListenVolume();
        });
        preferencesCard.addView(lockedAudio);
        addSettingsRow(preferencesCard, "Talk setup", this::showTalkSetup);
        addSettingsRow(preferencesCard, "Room sensors", this::showRoomSetup);
        addSettingsRow(preferencesCard, "Connection alert settings", this::openAlertSettings);
        addSettingsRow(preferencesCard, "Export settings", () -> showBackupPassword(null));
        addSettingsRow(preferencesCard, "Import settings", this::selectBackup);

        ScrollView sheet = new ScrollView(this);
        sheet.setAccessibilityPaneTitle("Settings");
        sheet.setBackground(panelBackground(SHEET, 26));
        sheet.setClipToOutline(true);
        sheet.addView(content);
        return sheet;
    }

    @Override protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putByteArray(PENDING_BACKUP, pendingEncryptedBackup);
    }

    private void selectBackup() {
        if (backupBusy) return;
        openDocument(new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*"), IMPORT_SETTINGS);
    }

    private void openDocument(Intent intent, int request) {
        try {
            startActivityForResult(intent.addCategory(Intent.CATEGORY_OPENABLE), request);
        } catch (android.content.ActivityNotFoundException unavailable) {
            pendingEncryptedBackup = null;
            Toast.makeText(this, "No file picker is available.", Toast.LENGTH_LONG).show();
        }
    }

    private void showBackupPassword(Uri fileToImport) {
        if (backupBusy) return;
        boolean exporting = fileToImport == null;
        LinearLayout fields = new LinearLayout(this);
        fields.setOrientation(LinearLayout.VERTICAL);
        fields.setPadding(dp(20), 0, dp(20), 0);
        int passwordInput = InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD;
        EditText password = talkField(fields, "Backup passphrase", "", passwordInput);
        EditText confirm = exporting ? talkField(fields, "Confirm passphrase", "", passwordInput) : null;
        password.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        if (confirm != null) confirm.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(exporting ? "Export settings" : "Import settings")
                .setMessage(exporting
                        ? "Choose a passphrase of at least 12 characters. You’ll need it to open this backup on your other phone."
                        : "Enter the backup passphrase to replace the Nursery Stream settings on this phone.")
                .setView(fields).setNegativeButton("Cancel", null)
                .setPositiveButton(exporting ? "Choose where to save" : "Import", null).create();
        showSettingsDialog(dialog);
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            int length = password.length();
            if (length > 256 || length < (exporting ? 12 : 1)) {
                password.setError(exporting ? "Use 12 to 256 characters." : "Enter the backup passphrase.");
                return;
            }
            char[] secret = new char[length];
            password.getText().getChars(0, length, secret, 0);
            if (exporting) {
                char[] repeated = new char[confirm.length()];
                confirm.getText().getChars(0, repeated.length, repeated, 0);
                boolean matches = Arrays.equals(secret, repeated);
                Arrays.fill(repeated, '\0');
                if (!matches) {
                    Arrays.fill(secret, '\0');
                    confirm.setError("The passphrases don’t match.");
                    return;
                }
            }
            password.getText().clear();
            if (confirm != null) confirm.getText().clear();
            dialog.dismiss();
            if (exporting) beginExport(secret);
            else finishImport(fileToImport, secret);
        });
    }

    private void beginExport(char[] password) {
        Map<String, String> snapshot = SettingsBackup.capture(preferences().getAll());
        runBackupTask(() -> {
            try {
                return SettingsBackup.encrypt(snapshot, password);
            } finally {
                Arrays.fill(password, '\0');
            }
        }, encrypted -> {
            pendingEncryptedBackup = encrypted;
            openDocument(new Intent(Intent.ACTION_CREATE_DOCUMENT)
                    .setType("application/octet-stream")
                    .putExtra(Intent.EXTRA_TITLE, "nursery-stream.nurserybackup"), EXPORT_SETTINGS);
        }, "Could not create the settings backup.");
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        Uri file = result == RESULT_OK && data != null ? data.getData() : null;
        if (request == IMPORT_SETTINGS && file != null) showBackupPassword(file);
        if (request != EXPORT_SETTINGS) return;
        byte[] encrypted = pendingEncryptedBackup;
        pendingEncryptedBackup = null;
        if (file == null) return;
        runBackupTask(() -> {
            if (encrypted == null) throw new IOException("No pending backup");
            try (OutputStream output = getContentResolver().openOutputStream(file, "wt")) {
                if (output == null) throw new IOException("No output stream");
                output.write(encrypted);
            }
            return file;
        }, saved -> Toast.makeText(this, "Encrypted settings exported.", Toast.LENGTH_SHORT).show(),
                "Could not save the settings backup.");
    }

    private void finishImport(Uri file, char[] password) {
        runBackupTask(() -> {
            try (InputStream input = getContentResolver().openInputStream(file)) {
                if (input == null) throw new IOException("No input stream");
                Map<String, String> imported = SettingsBackup.decrypt(input, password);
                validateImportedSettings(imported);
                return imported;
            } finally {
                Arrays.fill(password, '\0');
            }
        }, this::applyImportedSettings, "Could not import this Nursery Stream backup.");
    }

    private static void validateImportedSettings(Map<String, String> imported) throws IOException {
        String raw = imported.getOrDefault(URL, "");
        if (!raw.isEmpty()) {
            String stream = localRtspUrl(raw);
            if (stream == null) throw new IOException("Invalid camera stream");
            imported.put(URL, stream);
        }
        String room = imported.getOrDefault("room_server", "");
        if (!room.isEmpty() && (RoomSensors.serverAddress(room) == null
                || !RoomSensors.isSensor(imported.getOrDefault("room_temperature", ""))
                || !RoomSensors.isSensor(imported.getOrDefault("room_humidity", ""))
                || imported.getOrDefault("room_token", "").isEmpty())) {
            throw new IOException("Invalid room sensor configuration");
        }
        String pin = imported.getOrDefault("talk_pin", "");
        String camera = imported.getOrDefault("talk_camera", "");
        if ((!pin.isEmpty() && !pin.matches("[0-9a-fA-F]{64}"))
                || (!camera.isEmpty() && !camera.matches("[0-9a-fA-F]{24}"))) {
            throw new IOException("Invalid talk configuration");
        }
    }

    private void applyImportedSettings(Map<String, String> imported) {
        SharedPreferences prefs = preferences();
        String previousStream = prefs.getString(URL, "");
        SharedPreferences.Editor edit = prefs.edit();
        for (String key : SettingsBackup.TEXT_KEYS) {
            String value = imported.get(key);
            if (value == null) edit.remove(key);
            else edit.putString(key, value);
        }
        for (String key : SettingsBackup.BOOLEAN_KEYS) {
            String value = imported.get(key);
            if (value == null) edit.remove(key);
            else edit.putBoolean(key, Boolean.parseBoolean(value));
        }
        edit.apply();
        String stream = prefs.getString(URL, "");
        boolean play = !stream.isEmpty() && prefs.getBoolean(AUTO_PLAY, true);
        boolean playing = service != null && service.isPlayingRequested();
        autoStartAttempted = true;
        urlInput.setText(stream);
        lockedAudio.setChecked(prefs.getBoolean(PlaybackService.LOCKED_AUDIO, true));
        if (service != null) service.updateListenVolume();
        if (play && (!playing || !stream.equals(previousStream))) launchPlayback(stream);
        if (!play && playing) {
            startService(new Intent(this, PlaybackService.class).setAction(PlaybackService.ACTION_STOP));
        }
        refreshRoomSensors();
        closeMenu();
        Toast.makeText(this, "Settings imported.", Toast.LENGTH_SHORT).show();
        if (play) requestAlertPermission();
    }

    private interface BackupTask<T> { T run() throws Exception; }

    private <T> void runBackupTask(BackupTask<T> task, Consumer<T> success, String failure) {
        backupBusy = true;
        new Thread(() -> {
            try {
                T result = task.run();
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    if (resumed) {
                        backupBusy = false;
                        success.accept(result);
                    } else {
                        pendingBackupResult = () -> {
                            backupBusy = false;
                            success.accept(result);
                        };
                    }
                });
            } catch (Exception error) {
                runOnUiThread(() -> {
                    backupBusy = false;
                    if (!isFinishing() && !isDestroyed()) {
                        String message = error instanceof BadPaddingException
                                ? "Incorrect passphrase or damaged backup." : failure;
                        Toast.makeText(this, message, Toast.LENGTH_LONG).show();
                    }
                });
            }
        }, "NurserySettingsBackup").start();
    }

    private Button sheetButton(String label, int text, int background) {
        Button button = new Button(this);
        button.setText(label);
        button.setAllCaps(false);
        button.setTextSize(15);
        button.setTextColor(text);
        button.setPadding(dp(8), 0, dp(8), 0);
        button.setMinWidth(0);
        button.setMinHeight(0);
        button.setStateListAnimator(null);
        button.setBackground(buttonBackground(background, 12));
        return button;
    }

    private void addSettingsRow(LinearLayout group, String label, Runnable action) {
        View divider = new View(this);
        divider.setBackgroundColor(0xff34424e);
        LinearLayout.LayoutParams dividerParams = new LinearLayout.LayoutParams(-1, dp(1));
        dividerParams.setMargins(dp(10), 0, dp(10), 0);
        group.addView(divider, dividerParams);

        Button row = sheetButton(label, TEXT, CARD);
        row.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        row.setPadding(dp(10), dp(8), dp(10), dp(8));
        row.setMinHeight(dp(52));
        row.setCompoundDrawablesRelativeWithIntrinsicBounds(0, 0, R.drawable.ic_settings_chevron, 0);
        row.setCompoundDrawablePadding(dp(8));
        row.setOnClickListener(v -> action.run());
        group.addView(row, new LinearLayout.LayoutParams(-1, -2));
    }

    @Override
    protected void onStart() {
        super.onStart();
        refreshRoomSensors();
        if (!bound) {
            bound = bindService(new Intent(this, PlaybackService.class), connection, Context.BIND_AUTO_CREATE);
        }
    }

    @Override protected void onResume() {
        super.onResume();
        resumed = true;
        Runnable result = pendingBackupResult;
        pendingBackupResult = null;
        if (result != null) result.run();
    }

    @Override protected void onPause() {
        resumed = false;
        stopTalk();
        super.onPause();
    }

    @Override protected void onStop() {
        roomSensors.stop();
        super.onStop();
    }

    @Override public void onWindowFocusChanged(boolean focused) {
        super.onWindowFocusChanged(focused);
        if (!focused) stopTalk();
    }

    @Override
    public void onConfigurationChanged(Configuration configuration) {
        super.onConfigurationChanged(configuration);
        stopTalk();
        applyOrientationUi();
        viewport.post(this::clampAndApplyZoom);
    }

    @Override
    protected void onDestroy() {
        roomSensors.close();
        if (bound) {
            if (service != null) {
                service.removeStatusListener(statusListener);
                service.detachVideo();
            }
            unbindService(connection);
            bound = false;
            service = null;
        }
        super.onDestroy();
    }

    private GradientDrawable panelBackground(int color, int radius) {
        GradientDrawable background = new GradientDrawable();
        background.setColor(color);
        background.setCornerRadius(dp(radius));
        return background;
    }

    private RippleDrawable buttonBackground(int color, int radius) {
        return new RippleDrawable(ColorStateList.valueOf(0x40ffffff),
                panelBackground(color, radius), panelBackground(Color.WHITE, radius));
    }

    private void showStreamStatus(PlaybackService.Connection state, String detail) {
        streamState = state;
        if (state != PlaybackService.Connection.LIVE) stopTalk();
        connectionBadge.setText(state.label);
        connectionBadge.setTextColor(switch (state) {
            case LIVE -> 0xff9aefc7;
            case CONNECTING, RECONNECTING -> 0xffffd58e;
            case OFFLINE -> 0xffffaaa5;
            case STOPPED -> 0xffe1e9ee;
        });
        connectionBadge.setBackground(panelBackground(0xe61c2228, 14));
        status.setText(detail.isEmpty() ? state.label : detail);
        boolean offline = state == PlaybackService.Connection.OFFLINE;
        playbackProblem.setText(detail.isEmpty() ? "Camera feed interrupted. Trying to reconnect…" : detail);
        playbackProblem.setVisibility(offline ? View.VISIBLE : View.GONE);
        talkButton.setEnabled(state == PlaybackService.Connection.LIVE);
        talkButton.setAlpha(talkButton.isEnabled() ? 1f : 0.55f);
    }

    private boolean handleTalkGesture(MotionEvent event) {
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN -> startTalk();
            case MotionEvent.ACTION_MOVE -> {
                if (event.getX() < 0 || event.getX() >= talkButton.getWidth()
                        || event.getY() < 0 || event.getY() >= talkButton.getHeight()) stopTalk();
            }
            case MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> stopTalk();
            default -> { }
        }
        return true;
    }

    private boolean handleTalkKey(int keyCode, KeyEvent event) {
        if (keyCode != KeyEvent.KEYCODE_DPAD_CENTER && keyCode != KeyEvent.KEYCODE_ENTER
                && keyCode != KeyEvent.KEYCODE_SPACE) return false;
        if (event.getAction() == KeyEvent.ACTION_UP) stopTalk();
        if (event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) startTalk();
        return true;
    }

    private void openAlertSettings() {
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED && !preferences().getBoolean("asked_alerts", false)) {
            preferences().edit().putBoolean("asked_alerts", true).apply();
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 42);
            return;
        }
        String action = getSystemService(android.app.NotificationManager.class).areNotificationsEnabled()
                ? Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS : Settings.ACTION_APP_NOTIFICATION_SETTINGS;
        startActivity(new Intent(action).putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName())
                .putExtra(Settings.EXTRA_CHANNEL_ID, PlaybackService.ALERT_CHANNEL));
    }

    private void refreshRoomSensors() {
        SharedPreferences prefs = preferences();
        String server = prefs.getString("room_server", "");
        if (server.isEmpty()) {
            roomSensors.stop();
            roomReadings.setVisibility(View.GONE);
            return;
        }
        roomReadings.setText("Reading room sensors…");
        roomReadings.setVisibility(View.VISIBLE);
        RoomSensors.Config config = new RoomSensors.Config(server, prefs.getString("room_token", ""),
                prefs.getString("room_temperature", ""), prefs.getString("room_humidity", ""));
        roomSensors.start(config, readings -> roomReadings.setText(readings.text()));
    }

    private void showRoomSetup() {
        SharedPreferences prefs = preferences();
        String savedServer = prefs.getString("room_server", "");
        LinearLayout fields = new LinearLayout(this);
        fields.setOrientation(LinearLayout.VERTICAL);
        fields.setPadding(dp(20), 0, dp(20), 0);
        EditText server = talkField(fields, "Home Assistant URL", savedServer,
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        EditText temperature = talkField(fields, "Temperature entity ID", prefs.getString("room_temperature", ""),
                InputType.TYPE_CLASS_TEXT);
        EditText humidity = talkField(fields, "Humidity entity ID", prefs.getString("room_humidity", ""),
                InputType.TYPE_CLASS_TEXT);
        EditText token = talkField(fields,
                savedServer.isEmpty() ? "Long-lived access token" : "Leave blank to keep saved token", "",
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(fields);
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("Room sensors")
                .setMessage("Enter your Home Assistant address and the two SwitchBot sensor entity IDs. "
                        + "Use HTTPS when available. Plain HTTP sends the token unencrypted over your network.")
                .setView(scroll).setNegativeButton("Cancel", null)
                .setNeutralButton("Clear", (d, which) -> {
                    prefs.edit().remove("room_server").remove("room_token")
                            .remove("room_temperature").remove("room_humidity").apply();
                    refreshRoomSensors();
                })
                .setPositiveButton("Save", null).create();
        showSettingsDialog(dialog);
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String address = RoomSensors.serverAddress(server.getText().toString().trim());
            String temperatureId = temperature.getText().toString().trim();
            String humidityId = humidity.getText().toString().trim();
            String secret = token.getText().toString().trim();
            if (address == null) { server.setError("Enter an HTTP or HTTPS URL"); return; }
            if (!RoomSensors.isSensor(temperatureId)) { temperature.setError("Use a sensor.* entity ID"); return; }
            if (!RoomSensors.isSensor(humidityId)) { humidity.setError("Use a sensor.* entity ID"); return; }
            if (secret.isEmpty() && address.equals(savedServer)) secret = prefs.getString("room_token", "");
            if (secret.isEmpty()) { token.setError("Enter a Home Assistant access token"); return; }
            prefs.edit().putString("room_server", address).putString("room_token", secret)
                    .putString("room_temperature", temperatureId).putString("room_humidity", humidityId).apply();
            dialog.dismiss();
            closeMenu();
            refreshRoomSensors();
        });
    }

    private boolean handleGesture(MotionEvent event) {
        scaleDetector.onTouchEvent(event);
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                lastX = event.getX();
                lastY = event.getY();
                return true;
            case MotionEvent.ACTION_MOVE:
                if (event.getPointerCount() == 1 && !scaleDetector.isInProgress() && scale > 1f) {
                    offsetX += event.getX() - lastX;
                    offsetY += event.getY() - lastY;
                    clampAndApplyZoom();
                }
                lastX = event.getX();
                lastY = event.getY();
                return true;
            default:
                return true;
        }
    }

    private void clampAndApplyZoom() {
        float maxX = viewport.getWidth() * (scale - 1f) / 2f;
        float maxY = viewport.getHeight() * (scale - 1f) / 2f;
        offsetX = Math.max(-maxX, Math.min(maxX, offsetX));
        offsetY = Math.max(-maxY, Math.min(maxY, offsetY));
        video.setScaleX(scale);
        video.setScaleY(scale);
        video.setTranslationX(offsetX);
        video.setTranslationY(offsetY);
    }

    private void playFromInput() {
        String stream = localRtspUrl(urlInput.getText().toString().trim());
        if (stream == null) {
            status.setText("Enter a valid local RTSP or Protect RTSPS URL.");
            return;
        }
        SharedPreferences prefs = preferences();
        SharedPreferences.Editor edit = prefs.edit().putString(URL, stream).putBoolean(AUTO_PLAY, true);
        if (!stream.equals(prefs.getString(URL, ""))) edit.remove("talk_camera");
        edit.apply();
        urlInput.setText(stream);
        launchPlayback(stream);
        closeMenu();
        requestAlertPermission();
    }

    private void requestAlertPermission() {
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED && !preferences().getBoolean("asked_alerts", false)) {
            openAlertSettings();
        }
    }

    private void closeMenu() {
        setSettingsOpen(false);
        urlInput.clearFocus();
        InputMethodManager keyboard = getSystemService(InputMethodManager.class);
        if (keyboard != null) keyboard.hideSoftInputFromWindow(urlInput.getWindowToken(), 0);
    }

    private void setSettingsOpen(boolean open) {
        boolean wasOpen = settingsPanel.getVisibility() == View.VISIBLE;
        if (open) stopTalk();
        settingsPanel.setVisibility(open ? View.VISIBLE : View.GONE);
        settingsScrim.setVisibility(open ? View.VISIBLE : View.GONE);
        menuButton.setVisibility(open || isLandscape() ? View.GONE : View.VISIBLE);
        talkButton.setVisibility(open ? View.GONE : View.VISIBLE);
        if (open) talkStatus.setVisibility(View.GONE);
        if (Build.VERSION.SDK_INT >= 33 && open != wasOpen) {
            if (open) {
                getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                        OnBackInvokedDispatcher.PRIORITY_DEFAULT, settingsBackCallback);
            } else {
                getOnBackInvokedDispatcher().unregisterOnBackInvokedCallback(settingsBackCallback);
            }
        }
    }

    @Override public void onBackPressed() {
        if (settingsPanel.getVisibility() == View.VISIBLE) closeMenu();
        else super.onBackPressed();
    }

    private void launchPlayback(String stream) {
        Intent intent = new Intent(this, PlaybackService.class).setAction(PlaybackService.ACTION_PLAY);
        intent.putExtra(PlaybackService.EXTRA_URL, stream);
        startForegroundService(intent);
        showStreamStatus(PlaybackService.Connection.CONNECTING, "");
    }

    private void stopPlayback() {
        stopTalk();
        preferences().edit().putBoolean(AUTO_PLAY, false).apply();
        startService(new Intent(this, PlaybackService.class).setAction(PlaybackService.ACTION_STOP));
        showStreamStatus(PlaybackService.Connection.STOPPED, "");
    }

    private void startTalk() {
        if (talking || streamState != PlaybackService.Connection.LIVE || service == null) return;
        SharedPreferences prefs = preferences();
        String host = Uri.parse(prefs.getString(URL, "")).getHost();
        String camera = prefs.getString("talk_camera", "");
        String key = prefs.getString("talk_key", "");
        if (host == null || !host.equalsIgnoreCase(prefs.getString("talk_host", ""))
                || camera.isEmpty() || key.isEmpty()) {
            stopTalk();
            if (isLandscape()) showTalkStatus("Rotate to portrait to set up talk.");
            else showTalkSetup();
            return;
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            stopTalk();
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, 41);
            return;
        }
        talkStatus.setVisibility(View.GONE);
        talking = true;
        talkButton.setPressed(true);
        talkButton.setContentDescription("Release to stop talking");
        service.setTalking(true);
        talkback.start(new Talkback.Config(host, camera, key, prefs.getString("talk_pin", "")),
                (active, message) -> {
                    if (!active) {
                        stopTalk();
                        showTalkStatus(message);
                    }
                });
    }

    @Override public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grants) {
        super.onRequestPermissionsResult(requestCode, permissions, grants);
        if (requestCode == 41) {
            boolean granted = grants.length > 0 && grants[0] == PackageManager.PERMISSION_GRANTED;
            showTalkStatus(granted ? "Microphone permission granted. Hold to talk."
                    : "Microphone access is off. Allow it in Android Settings → Apps → Nursery Stream → Permissions.");
        }
    }

    private void stopTalk() {
        if (talkButton == null) return;
        talkButton.setPressed(false);
        talkButton.setContentDescription("Hold to talk");
        if (!talking) return;
        talking = false;
        talkback.stop();
        if (service != null) service.setTalking(false);
        talkStatus.setVisibility(View.GONE);
    }

    private void showTalkStatus(String message) {
        talkStatus.setText(message);
        talkStatus.setVisibility(View.VISIBLE);
    }

    private void showTalkSetup() {
        SharedPreferences prefs = preferences();
        String host = Uri.parse(prefs.getString(URL, "")).getHost();
        if (host == null || host.isEmpty()) {
            Toast.makeText(this, "Save a camera stream before setting up Talk.", Toast.LENGTH_LONG).show();
            return;
        }
        boolean sameConsole = host.equalsIgnoreCase(prefs.getString("talk_host", ""));
        LinearLayout fields = new LinearLayout(this);
        fields.setOrientation(LinearLayout.VERTICAL);
        fields.setPadding(dp(20), 0, dp(20), 0);
        EditText camera = talkField(fields, "Protect camera ID",
                sameConsole ? prefs.getString("talk_camera", "") : "", InputType.TYPE_CLASS_TEXT);
        EditText key = talkField(fields, "Local Protect API key", "",
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        EditText pin = talkField(fields, "Console SHA-256 fingerprint (if self-signed)",
                sameConsole ? prefs.getString("talk_pin", "") : "", InputType.TYPE_CLASS_TEXT);
        Button findCamera = new Button(this);
        findCamera.setText("Find camera");
        fields.addView(findCamera);
        TextView lookupStatus = new TextView(this);
        lookupStatus.setTextColor(Color.WHITE);
        lookupStatus.setPadding(0, dp(8), 0, dp(12));
        lookupStatus.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        lookupStatus.setText("Enter the API key, then tap Find camera to choose the nursery camera.");
        fields.addView(lookupStatus);
        ScrollView setupScroll = new ScrollView(this);
        setupScroll.addView(fields);
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("Talk setup")
                .setMessage("Cloud Key: " + host + "\nLeave the key blank to keep a previously saved key for this console.")
                .setView(setupScroll).setNegativeButton("Cancel", null)
                .setNeutralButton("Clear", (d, which) -> prefs.edit().remove("talk_host")
                        .remove("talk_camera").remove("talk_key").remove("talk_pin").apply())
                .setPositiveButton("Save", null).create();
        showSettingsDialog(dialog);
        findCamera.setOnClickListener(view -> {
            camera.setError(null);
            String secret = talkKey(key, sameConsole, prefs);
            String fingerprint = talkFingerprint(pin);
            if (secret.isEmpty()) { key.setError("Enter a Protect API key"); return; }
            if (!validFingerprint(pin, fingerprint)) return;
            Talkback.Config config = new Talkback.Config(host, "", secret, fingerprint);
            findCamera.setEnabled(false);
            lookupStatus.setText("Looking for cameras on the Cloud Key…");
            InputMethodManager keyboard = getSystemService(InputMethodManager.class);
            if (keyboard != null) keyboard.hideSoftInputFromWindow(findCamera.getWindowToken(), 0);
            new Thread(() -> {
                try {
                    var cameras = Talkback.cameras(config);
                    runOnUiThread(() -> {
                        if (!dialog.isShowing() || isFinishing()) return;
                        findCamera.setEnabled(true);
                        if (cameras.isEmpty()) {
                            lookupStatus.setText("The API key worked, but Protect returned no cameras. Check that this Cloud Key manages the G4 Instant.");
                            return;
                        }
                        lookupStatus.setText("Protect connected. Choose the nursery camera.");
                        String[] names = cameras.stream().map(Talkback.Camera::name).toArray(String[]::new);
                        cameraPicker = new AlertDialog.Builder(this).setTitle("Select the nursery camera")
                                .setItems(names, (picker, selected) -> {
                                    camera.setText(cameras.get(selected).id());
                                    lookupStatus.setText("Selected " + cameras.get(selected).name() + ". Tap Save.");
                                })
                                .setNegativeButton("Cancel", null).show();
                    });
                } catch (Exception error) {
                    String message = Talkback.failureMessage(error, "Find camera");
                    runOnUiThread(() -> {
                        if (!dialog.isShowing() || isFinishing()) return;
                        findCamera.setEnabled(true);
                        lookupStatus.setText(message);
                        setupScroll.post(() -> setupScroll.fullScroll(View.FOCUS_DOWN));
                    });
                }
            }, "NurseryCameraList").start();
        });
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            String id = camera.getText().toString().trim();
            String secret = talkKey(key, sameConsole, prefs);
            String fingerprint = talkFingerprint(pin);
            if (!id.matches("[0-9a-fA-F]{24}")) {
                lookupStatus.setText("Choose a camera with Find camera, or enter its 24-character Protect ID.");
                return;
            }
            if (secret.isEmpty()) { key.setError("Enter a Protect API key"); return; }
            if (!validFingerprint(pin, fingerprint)) return;
            prefs.edit().putString("talk_host", host).putString("talk_camera", id)
                    .putString("talk_key", secret).putString("talk_pin", fingerprint).apply();
            Toast.makeText(this, "Talk setup saved", Toast.LENGTH_SHORT).show();
            dialog.dismiss();
        });
    }

    private String talkKey(EditText key, boolean sameConsole, SharedPreferences prefs) {
        String entered = key.getText().toString().trim();
        return entered.isEmpty() && sameConsole ? prefs.getString("talk_key", "") : entered;
    }

    private static String talkFingerprint(EditText pin) {
        return pin.getText().toString().replaceAll("[:\\s]", "");
    }

    private static boolean validFingerprint(EditText pin, String fingerprint) {
        if (fingerprint.isEmpty() || fingerprint.matches("[0-9a-fA-F]{64}")) return true;
        pin.setError("Enter the certificate’s SHA-256 fingerprint");
        return false;
    }

    private EditText talkField(LinearLayout parent, String hint, String value, int inputType) {
        EditText field = new EditText(this);
        field.setSingleLine(true);
        field.setInputType(inputType);
        field.setHint(hint);
        field.setText(value);
        parent.addView(field);
        return field;
    }

    private static String localRtspUrl(String raw) {
        raw = raw.replace("\\://", "://");
        Uri uri;
        try { uri = Uri.parse(raw); } catch (Exception e) { return null; }
        if (uri.getHost() == null || uri.getHost().isEmpty() || uri.getPath() == null || uri.getPath().length() < 2) return null;
        if ("rtsp".equalsIgnoreCase(uri.getScheme())) return raw;
        if (!"rtsps".equalsIgnoreCase(uri.getScheme()) || uri.getPort() != 7441) return null;
        return uri.buildUpon().scheme("rtsp").encodedAuthority(uri.getHost() + ":7447")
                .clearQuery().build().toString();
    }

    private void applyOrientationUi() {
        boolean landscape = isLandscape();
        menuButton.setVisibility(landscape || settingsPanel.getVisibility() == View.VISIBLE
                ? View.GONE : View.VISIBLE);
        if (landscape) {
            if (settingsPanel.getVisibility() == View.VISIBLE) closeMenu();
            if (cameraPicker != null) cameraPicker.dismiss();
            if (settingsDialog != null) settingsDialog.dismiss();
        }
        int flags = View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION;
        if (landscape) flags |= View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY;
        getWindow().getDecorView().setSystemUiVisibility(flags);
        getWindow().getDecorView().requestApplyInsets();
    }

    private void showSettingsDialog(AlertDialog dialog) {
        settingsDialog = dialog;
        dialog.setOnDismissListener(ignored -> {
            if (settingsDialog == dialog) settingsDialog = null;
        });
        dialog.show();
    }

    private boolean isLandscape() {
        return getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE;
    }

    private SharedPreferences preferences() { return getSharedPreferences(PREFS, MODE_PRIVATE); }
    private int dp(int px) { return Math.round(px * getResources().getDisplayMetrics().density); }
}
