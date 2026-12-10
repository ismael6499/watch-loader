package com.nitsutech.watchloader.ui;

import android.Manifest;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.ImageView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.OnBackPressedCallback;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.ItemTouchHelper;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.transition.TransitionManager;

import com.google.android.gms.wearable.Node;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.snackbar.Snackbar;
import com.nitsutech.watchloader.R;
import com.nitsutech.watchloader.agent.WatchAgentBus;
import com.nitsutech.watchloader.agent.WatchAgentController;
import com.nitsutech.watchloader.agent.WatchAgentLeaseStore;
import com.nitsutech.watchloader.agent.WatchAgentProvider;
import com.nitsutech.watchloader.common.FormatUtils;
import com.nitsutech.watchloader.common.InstallResult;
import com.nitsutech.watchloader.common.TransferMetadata;
import com.nitsutech.watchloader.common.WatchControlResult;
import com.nitsutech.watchloader.common.WatchProtocol;
import com.nitsutech.watchloader.common.WatchStatus;
import com.nitsutech.watchloader.data.ApkInspector;
import com.nitsutech.watchloader.data.DashboardCardOrderRepository;
import com.nitsutech.watchloader.data.StagedPackage;
import com.nitsutech.watchloader.data.TransferHistoryRepository;
import com.nitsutech.watchloader.databinding.ActivityMainBinding;
import com.nitsutech.watchloader.shortcut.ShortcutHelper;
import com.nitsutech.watchloader.wearable.PhoneControlHelper;
import com.nitsutech.watchloader.wearable.PhoneNsdDiscovery;
import com.nitsutech.watchloader.wearable.PhoneTransferService;
import com.nitsutech.watchloader.wearable.PhoneWearBridge;
import com.nitsutech.watchloader.wearable.TransferStateBus;
import com.nitsutech.watchloader.wearable.WatchAdbEnableBus;
import com.nitsutech.watchloader.wearable.WatchAdbEnableService;

import java.text.DateFormat;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Date;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Main phone interface for WatchLoader: watch status & remote Wi-Fi/ADB Wi-Fi control,
 * APK picker/share receiver, fast Wi-Fi upload (with Bluetooth fallback), and history.
 */
public class MainActivity extends AppCompatActivity
        implements TransferStateBus.Listener, WatchAdbEnableBus.Listener, WatchAgentBus.Listener {

    private enum Screen {
        DASHBOARD,
        SETUP_GUIDE,
        HISTORY_DETAIL,
        SHORTCUTS
    }

    private ActivityMainBinding binding;
    private TransferHistoryRepository historyRepo;
    private DashboardCardOrderRepository cardOrderRepo;
    private PhoneNsdDiscovery nsdDiscovery;
    private HistoryAdapter historyAdapter;
    private final ExecutorService ioExecutor = Executors.newCachedThreadPool();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private final Deque<Screen> navStack = new ArrayDeque<>();
    private final OnBackPressedCallback backCallback = new OnBackPressedCallback(false) {
        @Override
        public void handleOnBackPressed() {
            if (navStack.size() > 1) {
                navStack.pop();
                renderCurrentScreen();
            }
        }
    };

    private StagedPackage stagedPackage;
    private PhoneWearBridge.WatchSnapshot watchSnapshot;
    private String preferredNodeId = "";
    private InstallResult selectedDetailItem;
    private boolean updatingRemoteSwitches = false;
    private boolean updatingPhoneSwitch = false;
    private boolean updatingAgentSwitch = false;
    private final Runnable agentLeaseTicker = new Runnable() {
        @Override
        public void run() {
            renderPhoneAdbCard();
        }
    };

    private final ActivityResultLauncher<String> notificationPermissionLauncher =
            registerForActivityResult(new ActivityResultContracts.RequestPermission(), ignored -> {
            });
    private final ActivityResultLauncher<String[]> openDocumentLauncher =
            registerForActivityResult(new ActivityResultContracts.OpenDocument(), uri -> {
                if (uri != null) {
                    inspectSelectedUri(uri);
                }
            });

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        binding = ActivityMainBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());

        historyRepo = new TransferHistoryRepository(this);
        cardOrderRepo = new DashboardCardOrderRepository(this);
        nsdDiscovery = new PhoneNsdDiscovery(this);
        nsdDiscovery.setListener((hostIp, port) -> runOnUiThread(() -> {
            renderWatchStatus();
            renderPhoneAdbCard();
        }));

        navStack.push(Screen.DASHBOARD);
        getOnBackPressedDispatcher().addCallback(this, backCallback);

        setupDashboard();
        applyDashboardCardOrder(false);
        setupGuideScreen();
        setupDetailScreen();
        setupShortcutsScreen();
        ShortcutHelper.updateDynamicShortcuts(this);
        reloadHistory();
        renderCurrentScreen();
        ensureNotificationPermission();

        handleIncomingIntent(getIntent());
    }

    private void ensureNotificationPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                && ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                        != PackageManager.PERMISSION_GRANTED) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS);
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleIncomingIntent(intent);
    }

    @Override
    protected void onStart() {
        super.onStart();
        WatchAdbEnableService.clearResultNotification(this);
        WatchAdbEnableBus.getInstance().setUiInForeground(true);
        WatchAdbEnableBus.getInstance().addListener(this);
        WatchAgentBus.getInstance().addListener(this);
        TransferStateBus.getInstance().addListener(this);
        nsdDiscovery.start();
        renderPhoneAdbCard();
        refreshWatchStatus();
        String pendingAdbError = WatchAdbEnableBus.getInstance().consumePendingError();
        if (!pendingAdbError.isEmpty()) {
            Snackbar.make(binding.getRoot(), pendingAdbError, Snackbar.LENGTH_LONG).show();
        }
    }

    @Override
    protected void onStop() {
        WatchAdbEnableBus.getInstance().setUiInForeground(false);
        WatchAdbEnableBus.getInstance().removeListener(this);
        WatchAgentBus.getInstance().removeListener(this);
        mainHandler.removeCallbacksAndMessages(null);
        nsdDiscovery.stop();
        TransferStateBus.getInstance().removeListener(this);
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        ioExecutor.shutdownNow();
        super.onDestroy();
    }

    private void setupDashboard() {
        binding.dashboard.toolbar.setOnMenuItemClickListener(item -> {
            int itemId = item.getItemId();
            if (itemId == R.id.action_shortcuts) {
                pushScreen(Screen.SHORTCUTS);
                return true;
            }
            if (itemId == R.id.action_reorder_cards) {
                showReorderCardsDialog();
                return true;
            }
            if (itemId == R.id.action_setup_guide) {
                pushScreen(Screen.SETUP_GUIDE);
                return true;
            }
            return false;
        });

        binding.dashboard.swipeRefresh.setOnRefreshListener(() -> {
            nsdDiscovery.refresh();
            refreshWatchStatus();
        });
        binding.dashboard.btnRefreshWatch.setOnClickListener(v -> {
            nsdDiscovery.refresh();
            refreshWatchStatus();
        });
        binding.dashboard.btnOpenSetupGuide.setOnClickListener(v -> pushScreen(Screen.SETUP_GUIDE));
        binding.dashboard.chipPermissionStatus.setOnClickListener(v -> pushScreen(Screen.SETUP_GUIDE));
        binding.dashboard.chipSecurePermission.setOnClickListener(v -> pushScreen(Screen.SETUP_GUIDE));

        binding.dashboard.cardWatchStatus.setOnClickListener(v -> {
            if (watchSnapshot != null && watchSnapshot.connectedNodes.size() > 1) {
                showWatchNodePicker(watchSnapshot.connectedNodes);
            }
        });

        binding.dashboard.btnWatchWifiWake.setOnClickListener(
                v -> sendRemoteControl(WatchProtocol.CMD_ENABLE_WIFI));
        binding.dashboard.btnWatchWifiRelease.setOnClickListener(
                v -> sendRemoteControl(WatchProtocol.CMD_DISABLE_WIFI));

        binding.dashboard.switchAdbWifi.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (updatingRemoteSwitches) {
                return;
            }
            if (isChecked) {
                startEnableWatchAdbFlow();
            } else {
                WatchAdbEnableService.cancel(this);
                sendRemoteControl(WatchProtocol.CMD_DISABLE_ADB_WIFI);
            }
        });
        binding.dashboard.btnCancelAdbEnable.setOnClickListener(v -> WatchAdbEnableService.cancel(this));

        binding.dashboard.btnCopyAdbConnect.setOnClickListener(v -> {
            CharSequence cmd = binding.dashboard.textAdbConnectCmd.getText();
            if (cmd != null && cmd.length() > 0) {
                copyText("ADB Connect", cmd.toString(), R.string.toast_adb_connect_copied);
            }
        });

        binding.dashboard.btnOpenWatchDebugging.setOnClickListener(
                v -> sendRemoteControl(WatchProtocol.CMD_OPEN_WIRELESS_DEBUGGING));
        binding.dashboard.btnOpenWatchWifiSettings.setOnClickListener(
                v -> sendRemoteControl(WatchProtocol.CMD_OPEN_WIFI_SETTINGS));

        binding.dashboard.chipPhoneSecurePerm.setOnClickListener(v -> pushScreen(Screen.SETUP_GUIDE));
        binding.dashboard.switchPhoneAdbWifi.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (updatingPhoneSwitch) {
                return;
            }
            String phoneIp = PhoneControlHelper.resolveActiveWifiIpv4(this);
            nsdDiscovery.clearHost(phoneIp);
            String err = PhoneControlHelper.setAdbWifiEnabled(this, isChecked);
            if (!err.isEmpty()) {
                Snackbar.make(binding.getRoot(), err, Snackbar.LENGTH_LONG).show();
            } else if (isChecked) {
                nsdDiscovery.refresh();
                mainHandler.postDelayed(this::renderPhoneAdbCard, 1200L);
                mainHandler.postDelayed(this::renderPhoneAdbCard, 2800L);
            }
            renderPhoneAdbCard();
        });
        binding.dashboard.btnCopyPhoneAdbConnect.setOnClickListener(v -> {
            CharSequence cmd = binding.dashboard.textPhoneAdbConnectCmd.getText();
            if (cmd != null && cmd.length() > 0) {
                copyText("Phone ADB Connect", cmd.toString(), R.string.toast_adb_connect_copied);
            }
        });
        binding.dashboard.btnOpenPhoneDebugging.setOnClickListener(
                v -> PhoneControlHelper.openWirelessDebuggingSettings(this));

        binding.dashboard.switchAgentControl.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (updatingAgentSwitch) {
                return;
            }
            WatchAgentController.setAgentControlEnabled(this, isChecked);
            renderPhoneAdbCard();
        });
        binding.dashboard.btnCopyAgentEndpoint.setOnClickListener(v -> copyText(
                "Agent Endpoint",
                "adb shell content call --uri content://" + WatchAgentProvider.AUTHORITY + " --method status",
                R.string.toast_agent_endpoint_copied));

        binding.dashboard.btnSelectApk.setOnClickListener(v -> launchFilePicker());
        binding.dashboard.btnClearStaged.setOnClickListener(v -> clearStagedPackage());
        binding.dashboard.btnSendInstall.setOnClickListener(v -> startSendToWatch());
        binding.dashboard.btnCancelTransfer.setOnClickListener(v -> {
            String fallbackNode = (watchSnapshot != null && watchSnapshot.selectedNode != null)
                    ? watchSnapshot.selectedNode.getId()
                    : "";
            PhoneTransferService.cancelActiveTransfer(this, fallbackNode);
        });

        historyAdapter = new HistoryAdapter(item -> {
            selectedDetailItem = item;
            bindHistoryDetail(item);
            pushScreen(Screen.HISTORY_DETAIL);
        });
        binding.dashboard.recyclerHistory.setLayoutManager(new LinearLayoutManager(this));
        binding.dashboard.recyclerHistory.setAdapter(historyAdapter);

        binding.dashboard.btnClearHistory.setOnClickListener(v -> {
            historyRepo.clear();
            reloadHistory();
            Toast.makeText(this, R.string.toast_history_cleared, Toast.LENGTH_SHORT).show();
        });
    }

    private void setupGuideScreen() {
        binding.setupGuide.toolbarSetup.setNavigationOnClickListener(
                v -> getOnBackPressedDispatcher().onBackPressed());

        binding.setupGuide.textAdbCommand.setText(WatchProtocol.ADB_GRANT_ALL_CMD);

        binding.setupGuide.btnCopyAdb.setOnClickListener(v ->
                copyText("ADB Command", WatchProtocol.ADB_GRANT_ALL_CMD, R.string.toast_command_copied));

        binding.setupGuide.btnShareAdb.setOnClickListener(v -> {
            Intent share = new Intent(Intent.ACTION_SEND);
            share.setType("text/plain");
            share.putExtra(Intent.EXTRA_TEXT, WatchProtocol.ADB_GRANT_ALL_CMD);
            startActivity(Intent.createChooser(share, getString(R.string.btn_share)));
        });

        binding.setupGuide.btnVerifyPermission.setOnClickListener(v -> {
            renderPhoneAdbCard();
            refreshWatchStatus();
        });
        binding.setupGuide.btnCopyPhoneAdbPerm.setOnClickListener(v ->
                copyText("Phone ADB Grant", WatchProtocol.ADB_GRANT_SECURE_CMD, R.string.toast_command_copied));
    }

    private void setupDetailScreen() {
        binding.historyDetail.toolbarDetail.setNavigationOnClickListener(
                v -> getOnBackPressedDispatcher().onBackPressed());
    }

    private void setupShortcutsScreen() {
        binding.shortcuts.toolbarShortcuts.setNavigationOnClickListener(
                v -> getOnBackPressedDispatcher().onBackPressed());

        binding.shortcuts.containerShortcuts.removeAllViews();
        LayoutInflater inflater = LayoutInflater.from(this);
        for (ShortcutHelper.ShortcutPreset preset : ShortcutHelper.getAvailablePresets()) {
            View card = inflater.inflate(
                    R.layout.item_shortcut_card, binding.shortcuts.containerShortcuts, false);
            ImageView iconView = card.findViewById(R.id.imageShortcutIcon);
            TextView titleView = card.findViewById(R.id.textShortcutTitle);
            TextView descView = card.findViewById(R.id.textShortcutDesc);
            View pinBtn = card.findViewById(R.id.btnPinShortcut);

            iconView.setImageResource(preset.iconRes);
            titleView.setText(preset.titleRes);
            descView.setText(preset.descRes);

            View.OnClickListener pinClick = v -> ShortcutHelper.pinShortcut(
                    this, preset, binding.shortcuts.switchShortcutOpenApp.isChecked());
            card.setOnClickListener(pinClick);
            pinBtn.setOnClickListener(pinClick);
            binding.shortcuts.containerShortcuts.addView(card);
        }
    }

    private void copyText(String label, String value, int toastResId) {
        ClipboardManager cm = getSystemService(ClipboardManager.class);
        if (cm != null) {
            cm.setPrimaryClip(ClipData.newPlainText(label, value));
            Toast.makeText(this, toastResId, Toast.LENGTH_SHORT).show();
        }
    }

    private void pushScreen(Screen screen) {
        if (navStack.peek() == screen) {
            return;
        }
        navStack.push(screen);
        renderCurrentScreen();
    }

    private void renderCurrentScreen() {
        Screen current = navStack.peek();
        if (current == null) {
            current = Screen.DASHBOARD;
        }
        binding.dashboard.getRoot().setVisibility(current == Screen.DASHBOARD ? View.VISIBLE : View.GONE);
        binding.setupGuide.getRoot().setVisibility(current == Screen.SETUP_GUIDE ? View.VISIBLE : View.GONE);
        binding.historyDetail.getRoot().setVisibility(current == Screen.HISTORY_DETAIL ? View.VISIBLE : View.GONE);
        binding.shortcuts.getRoot().setVisibility(current == Screen.SHORTCUTS ? View.VISIBLE : View.GONE);
        backCallback.setEnabled(navStack.size() > 1);
    }

    private void launchFilePicker() {
        openDocumentLauncher.launch(new String[]{
                "application/vnd.android.package-archive",
                "application/zip",
                "application/octet-stream",
                "*/*"
        });
    }

    private void handleIncomingIntent(Intent intent) {
        if (intent == null) {
            return;
        }
        String action = intent.getAction();
        Uri incomingUri = null;
        if (Intent.ACTION_SEND.equals(action)) {
            incomingUri = getStreamUri(intent);
        } else if (Intent.ACTION_VIEW.equals(action)) {
            incomingUri = intent.getData();
        }
        if (incomingUri != null) {
            while (navStack.size() > 1) {
                navStack.pop();
            }
            renderCurrentScreen();
            inspectSelectedUri(incomingUri);
        }
    }

    @SuppressWarnings("deprecation")
    private Uri getStreamUri(Intent intent) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            return intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri.class);
        }
        return intent.getParcelableExtra(Intent.EXTRA_STREAM);
    }

    private void inspectSelectedUri(Uri uri) {
        ioExecutor.execute(() -> {
            try {
                StagedPackage inspected = ApkInspector.stageAndInspect(this, uri);
                runOnUiThread(() -> {
                    stagedPackage = inspected;
                    renderStagedPackage();
                    refreshWatchStatus();
                });
            } catch (Exception e) {
                runOnUiThread(() -> Toast.makeText(
                        this, R.string.toast_invalid_package, Toast.LENGTH_LONG).show());
            }
        });
    }

    private void clearStagedPackage() {
        if (TransferStateBus.getInstance().getSnapshot().isBusy()) {
            return;
        }
        stagedPackage = null;
        ApkInspector.clearStagingCache(this);
        renderStagedPackage();
    }

    private void refreshWatchStatus() {
        String targetPkg = stagedPackage != null ? stagedPackage.metadata.packageName : "";
        ioExecutor.execute(() -> {
            PhoneWearBridge.WatchSnapshot snapshot =
                    PhoneWearBridge.fetchWatchSnapshot(this, preferredNodeId, targetPkg);
            runOnUiThread(() -> {
                watchSnapshot = snapshot;
                if (snapshot.watchStatus != null && !snapshot.watchStatus.adbWifiEnabled) {
                    WatchAgentController.onManualWatchAdbDisabled(this);
                }
                binding.dashboard.swipeRefresh.setRefreshing(false);
                renderWatchStatus();
                renderStagedPackage();
            });
        });
    }

    private void startEnableWatchAdbFlow() {
        if (watchSnapshot == null || watchSnapshot.selectedNode == null || !watchSnapshot.watchAppInstalled) {
            Toast.makeText(this, R.string.toast_watch_not_ready, Toast.LENGTH_SHORT).show();
            renderWatchStatus();
            return;
        }
        String nodeId = watchSnapshot.selectedNode.getId();
        String targetPkg = stagedPackage != null ? stagedPackage.metadata.packageName : "";
        if (watchSnapshot.watchStatus != null && !watchSnapshot.watchStatus.wifiIp.isEmpty()) {
            nsdDiscovery.clearHost(watchSnapshot.watchStatus.wifiIp);
        }
        WatchAdbEnableService.start(this, nodeId, targetPkg, watchSnapshot.watchStatus);
    }

    private void applyWatchAdbEnableSnapshot(WatchAdbEnableBus.Snapshot snapshot) {
        if (snapshot == null || !snapshot.active) {
            binding.dashboard.layoutAdbRetryProgress.setVisibility(View.INVISIBLE);
            binding.dashboard.layoutAdbConnectRow.setVisibility(View.VISIBLE);
            binding.dashboard.btnWatchWifiWake.setEnabled(true);
            binding.dashboard.btnWatchWifiRelease.setEnabled(true);
            binding.dashboard.switchAdbWifi.setEnabled(
                    watchSnapshot != null
                            && watchSnapshot.watchStatus != null
                            && watchSnapshot.watchStatus.hasWriteSecureSettings);
            return;
        }

        if (watchSnapshot != null && watchSnapshot.watchAppInstalled) {
            binding.dashboard.layoutRemoteControls.setVisibility(View.VISIBLE);
        }
        binding.dashboard.layoutAdbRetryProgress.setVisibility(View.VISIBLE);
        binding.dashboard.layoutAdbConnectRow.setVisibility(View.INVISIBLE);
        updatingRemoteSwitches = true;
        try {
            binding.dashboard.switchAdbWifi.setChecked(true);
        } finally {
            updatingRemoteSwitches = false;
        }
        binding.dashboard.switchAdbWifi.setEnabled(false);
        binding.dashboard.btnWatchWifiWake.setEnabled(false);
        binding.dashboard.btnWatchWifiRelease.setEnabled(false);

        switch (snapshot.phase) {
            case CONNECTING_WIFI:
                binding.dashboard.textWatchAdbEndpoint.setText(getString(
                        R.string.remote_adb_connecting_wifi,
                        snapshot.attempt,
                        snapshot.maxAttempts));
                break;
            case ENABLING_ADB:
                binding.dashboard.textWatchAdbEndpoint.setText(R.string.remote_adb_enabling);
                break;
            case WAKING_WIFI:
            default:
                binding.dashboard.textWatchAdbEndpoint.setText(getString(
                        R.string.remote_adb_waking_wifi,
                        snapshot.attempt,
                        snapshot.maxAttempts));
                break;
        }

        WatchStatus status = snapshot.latestStatus;
        if (status != null) {
            if (status.wifiConnected && !status.wifiIp.isEmpty()) {
                binding.dashboard.textWatchWifiIp.setText(
                        getString(R.string.remote_wifi_connected_ip, status.wifiIp));
            } else if (status.wifiEnabled) {
                binding.dashboard.textWatchWifiIp.setText(R.string.remote_wifi_connecting);
            }
        }
    }

    @Override
    public void onWatchAdbEnableStateChanged(WatchAdbEnableBus.Snapshot snapshot) {
        if (snapshot.latestStatus != null && watchSnapshot != null) {
            watchSnapshot = new PhoneWearBridge.WatchSnapshot(
                    watchSnapshot.connectedNodes,
                    watchSnapshot.selectedNode,
                    true,
                    snapshot.latestStatus);
        }
        applyWatchAdbEnableSnapshot(snapshot);
    }

    @Override
    public void onWatchAdbEnableFinished(boolean success, WatchStatus finalStatus, String errorMessage) {
        if (finalStatus != null && watchSnapshot != null) {
            watchSnapshot = new PhoneWearBridge.WatchSnapshot(
                    watchSnapshot.connectedNodes,
                    watchSnapshot.selectedNode,
                    true,
                    finalStatus);
        }
        if (success) {
            nsdDiscovery.refresh();
            if (finalStatus == null || finalStatus.adbWifiPort <= 0) {
                mainHandler.postDelayed(this::refreshWatchStatus, 2500L);
            }
        }
        renderWatchStatus();
        if (!success && errorMessage != null && !errorMessage.isEmpty()) {
            Snackbar.make(binding.getRoot(), errorMessage, Snackbar.LENGTH_LONG).show();
        }
    }

    @Override
    public void onWatchAdbEnableCancelled() {
        updatingRemoteSwitches = true;
        try {
            binding.dashboard.switchAdbWifi.setChecked(false);
        } finally {
            updatingRemoteSwitches = false;
        }
        applyWatchAdbEnableSnapshot(WatchAdbEnableBus.getInstance().getSnapshot());
        renderWatchStatus();
        nsdDiscovery.refresh();
        refreshWatchStatus();
    }

    @Override
    public void onAgentStateChanged() {
        renderPhoneAdbCard();
        refreshWatchStatus();
    }

    private void sendRemoteControl(String command) {
        if (watchSnapshot == null || watchSnapshot.selectedNode == null || !watchSnapshot.watchAppInstalled) {
            Toast.makeText(this, R.string.toast_watch_not_ready, Toast.LENGTH_SHORT).show();
            refreshWatchStatus();
            return;
        }
        String nodeId = watchSnapshot.selectedNode.getId();
        String targetPkg = stagedPackage != null ? stagedPackage.metadata.packageName : "";

        binding.dashboard.btnWatchWifiWake.setEnabled(false);
        binding.dashboard.btnWatchWifiRelease.setEnabled(false);
        binding.dashboard.switchAdbWifi.setEnabled(false);

        if (WatchProtocol.CMD_ENABLE_ADB_WIFI.equals(command) || WatchProtocol.CMD_DISABLE_ADB_WIFI.equals(command)) {
            if (watchSnapshot.watchStatus != null) {
                nsdDiscovery.clearHost(watchSnapshot.watchStatus.wifiIp);
            }
        }

        final Context appCtx = getApplicationContext();
        ioExecutor.execute(() -> {
            WatchControlResult result =
                    PhoneWearBridge.sendControlCommand(appCtx, nodeId, command, targetPkg);
            runOnUiThread(() -> {
                if (isDestroyed() || isFinishing()) {
                    return;
                }
                binding.dashboard.btnWatchWifiWake.setEnabled(true);
                binding.dashboard.btnWatchWifiRelease.setEnabled(true);
                binding.dashboard.switchAdbWifi.setEnabled(true);
                if (result.status != null && watchSnapshot != null) {
                    watchSnapshot = new PhoneWearBridge.WatchSnapshot(
                            watchSnapshot.connectedNodes,
                            watchSnapshot.selectedNode,
                            true,
                            result.status);
                }
                if (WatchProtocol.CMD_ENABLE_ADB_WIFI.equals(command)
                        || WatchProtocol.CMD_ENABLE_WIFI.equals(command)) {
                    nsdDiscovery.refresh();
                    if (result.status != null && result.status.adbWifiEnabled && result.status.adbWifiPort <= 0) {
                        mainHandler.postDelayed(this::refreshWatchStatus, 2500L);
                    } else if (WatchProtocol.CMD_ENABLE_WIFI.equals(command)
                            && result.status != null
                            && result.status.wifiEnabled
                            && !result.status.wifiConnected) {
                        mainHandler.postDelayed(this::refreshWatchStatus, 3000L);
                    }
                } else if (WatchProtocol.CMD_DISABLE_ADB_WIFI.equals(command)
                        || WatchProtocol.CMD_DISABLE_WIFI.equals(command)) {
                    WatchAgentController.onManualWatchAdbDisabled(appCtx);
                    nsdDiscovery.refresh();
                    mainHandler.postDelayed(this::refreshWatchStatus, 1500L);
                }
                renderWatchStatus();
                if (!result.success && !result.errorMessage.isEmpty()) {
                    Snackbar.make(binding.getRoot(), result.errorMessage, Snackbar.LENGTH_LONG).show();
                }
            });
        });
    }

    private void renderWatchStatus() {
        if (watchSnapshot == null) {
            binding.dashboard.textWatchName.setText(R.string.watch_checking);
            binding.dashboard.textWatchDetail.setText(R.string.watch_checking_detail);
            binding.dashboard.chipPermissionStatus.setText(R.string.permission_checking);
            binding.dashboard.chipSecurePermission.setVisibility(View.GONE);
            binding.dashboard.layoutRemoteControls.setVisibility(View.GONE);
            binding.dashboard.btnOpenSetupGuide.setVisibility(View.GONE);
            return;
        }

        Node node = watchSnapshot.selectedNode;
        if (node == null) {
            binding.dashboard.textWatchName.setText(R.string.watch_disconnected_title);
            binding.dashboard.textWatchDetail.setText(R.string.watch_disconnected_detail);
            binding.dashboard.chipPermissionStatus.setText(R.string.permission_unknown);
            applyChipColors(binding.dashboard.chipPermissionStatus, false, true);
            binding.dashboard.chipSecurePermission.setVisibility(View.GONE);
            binding.dashboard.layoutRemoteControls.setVisibility(View.GONE);
            binding.dashboard.btnOpenSetupGuide.setVisibility(View.GONE);
            binding.setupGuide.textSetupPermissionState.setText(R.string.watch_disconnected_title);
            return;
        }

        if (!watchSnapshot.watchAppInstalled) {
            binding.dashboard.textWatchName.setText(R.string.watch_app_missing_title);
            binding.dashboard.textWatchDetail.setText(
                    getString(R.string.watch_app_missing_detail, node.getDisplayName()));
            binding.dashboard.chipPermissionStatus.setText(R.string.permission_unknown);
            applyChipColors(binding.dashboard.chipPermissionStatus, false, true);
            binding.dashboard.chipSecurePermission.setVisibility(View.GONE);
            binding.dashboard.layoutRemoteControls.setVisibility(View.GONE);
            binding.dashboard.btnOpenSetupGuide.setVisibility(View.VISIBLE);
            binding.setupGuide.textSetupPermissionState.setText(R.string.watch_app_missing_title);
            return;
        }

        String displayTitle = getString(R.string.watch_connected_title, node.getDisplayName());
        if (watchSnapshot.connectedNodes.size() > 1) {
            displayTitle = node.getDisplayName() + " · "
                    + getString(R.string.watch_node_picker_hint, watchSnapshot.connectedNodes.size());
        }
        binding.dashboard.textWatchName.setText(displayTitle);

        WatchStatus status = watchSnapshot.watchStatus;
        if (status != null) {
            String modelDetail = status.watchModel.isEmpty()
                    ? getString(R.string.watch_connected_detail, status.sdkInt)
                    : status.watchModel + " · " + getString(R.string.watch_connected_detail, status.sdkInt);
            binding.dashboard.textWatchDetail.setText(modelDetail);

            if (status.canInstall) {
                binding.dashboard.chipPermissionStatus.setText(R.string.permission_granted);
                applyChipColors(binding.dashboard.chipPermissionStatus, true, false);
            } else {
                binding.dashboard.chipPermissionStatus.setText(R.string.permission_missing);
                applyChipColors(binding.dashboard.chipPermissionStatus, false, false);
            }

            binding.dashboard.chipSecurePermission.setVisibility(View.VISIBLE);
            if (status.hasWriteSecureSettings) {
                binding.dashboard.chipSecurePermission.setText(R.string.secure_perm_granted);
                applyChipColors(binding.dashboard.chipSecurePermission, true, false);
            } else {
                binding.dashboard.chipSecurePermission.setText(R.string.secure_perm_missing);
                applyChipColors(binding.dashboard.chipSecurePermission, false, false);
            }

            boolean needSetupGuide = !status.canInstall || !status.hasWriteSecureSettings;
            binding.dashboard.btnOpenSetupGuide.setVisibility(needSetupGuide ? View.VISIBLE : View.GONE);
            binding.setupGuide.textSetupPermissionState.setText(
                    needSetupGuide ? R.string.permission_missing : R.string.permission_granted);

            renderRemoteControls(status);
        } else {
            binding.dashboard.textWatchDetail.setText(node.getDisplayName());
            binding.dashboard.chipPermissionStatus.setText(R.string.permission_unknown);
            applyChipColors(binding.dashboard.chipPermissionStatus, false, true);
            binding.dashboard.chipSecurePermission.setVisibility(View.GONE);
            binding.dashboard.layoutRemoteControls.setVisibility(View.GONE);
            binding.dashboard.btnOpenSetupGuide.setVisibility(View.VISIBLE);
        }
    }

    private void renderRemoteControls(WatchStatus status) {
        binding.dashboard.layoutRemoteControls.setVisibility(View.VISIBLE);
        WatchAdbEnableBus.Snapshot enableSnap = WatchAdbEnableBus.getInstance().getSnapshot();
        if (enableSnap.active) {
            applyWatchAdbEnableSnapshot(enableSnap);
            return;
        }
        binding.dashboard.layoutAdbRetryProgress.setVisibility(View.INVISIBLE);

        updatingRemoteSwitches = true;
        try {
            binding.dashboard.switchAdbWifi.setChecked(status.adbWifiEnabled);
        } finally {
            updatingRemoteSwitches = false;
        }

        binding.dashboard.btnWatchWifiWake.setEnabled(true);
        binding.dashboard.btnWatchWifiRelease.setEnabled(true);
        binding.dashboard.switchAdbWifi.setEnabled(status.hasWriteSecureSettings);

        if (status.wifiConnected && !status.wifiIp.isEmpty()) {
            binding.dashboard.textWatchWifiIp.setText(
                    getString(R.string.remote_wifi_connected_ip, status.wifiIp));
        } else if (status.wifiEnabled) {
            binding.dashboard.textWatchWifiIp.setText(R.string.remote_wifi_auto_idle);
        } else {
            binding.dashboard.textWatchWifiIp.setText(R.string.remote_wifi_off_temp);
        }

        int resolvedPort = status.adbWifiPort;
        if (!status.wifiIp.isEmpty()) {
            int nsdPort = nsdDiscovery.getDiscoveredPort(status.wifiIp);
            if (nsdPort > 0) {
                resolvedPort = nsdPort;
            }
        }

        if (status.adbWifiEnabled) {
            if (!status.wifiIp.isEmpty() && resolvedPort > 0) {
                String endpoint = status.wifiIp + ":" + resolvedPort;
                binding.dashboard.textWatchAdbEndpoint.setText(
                        getString(R.string.remote_adb_on_endpoint, endpoint));
                renderAdbConnectPill(
                        binding.dashboard.layoutAdbConnectRow,
                        binding.dashboard.textAdbConnectCmd,
                        binding.dashboard.btnCopyAdbConnect,
                        endpoint);
            } else {
                binding.dashboard.textWatchAdbEndpoint.setText(R.string.remote_adb_waiting_port);
                renderAdbConnectPill(
                        binding.dashboard.layoutAdbConnectRow,
                        binding.dashboard.textAdbConnectCmd,
                        binding.dashboard.btnCopyAdbConnect,
                        "");
            }
        } else {
            binding.dashboard.textWatchAdbEndpoint.setText(R.string.remote_adb_off);
            renderAdbConnectPill(
                    binding.dashboard.layoutAdbConnectRow,
                    binding.dashboard.textAdbConnectCmd,
                    binding.dashboard.btnCopyAdbConnect,
                    "");
        }
    }

    private void renderAdbConnectPill(
            View row,
            android.widget.TextView cmdView,
            View copyBtn,
            String endpoint) {
        row.setVisibility(View.VISIBLE);
        boolean ready = endpoint != null && !endpoint.isEmpty();
        row.setAlpha(ready ? 1.0f : 0.45f);
        copyBtn.setEnabled(ready);
        cmdView.setText(ready ? ("adb connect " + endpoint) : getString(R.string.adb_connect_placeholder));
    }

    private void applyChipColors(com.google.android.material.chip.Chip chip, boolean granted, boolean neutral) {
        int bgColor;
        int textColor;
        if (neutral) {
            bgColor = ContextCompat.getColor(this, R.color.seed_surface_variant);
            textColor = ContextCompat.getColor(this, android.R.color.secondary_text_light);
        } else if (granted) {
            bgColor = ContextCompat.getColor(this, R.color.status_success_bg);
            textColor = ContextCompat.getColor(this, R.color.status_success);
        } else {
            bgColor = ContextCompat.getColor(this, R.color.status_warning_bg);
            textColor = ContextCompat.getColor(this, R.color.status_warning);
        }
        chip.setChipBackgroundColor(ColorStateList.valueOf(bgColor));
        chip.setTextColor(textColor);
    }

    private void renderPhoneAdbCard() {
        boolean hasSecure = PhoneControlHelper.hasWriteSecureSettings(this);
        boolean adbWifiOn = PhoneControlHelper.isAdbWifiEnabled(this);
        String phoneIp = PhoneControlHelper.resolveActiveWifiIpv4(this);

        updatingPhoneSwitch = true;
        try {
            binding.dashboard.switchPhoneAdbWifi.setChecked(adbWifiOn);
        } finally {
            updatingPhoneSwitch = false;
        }
        binding.dashboard.switchPhoneAdbWifi.setEnabled(hasSecure);
        binding.dashboard.chipPhoneSecurePerm.setVisibility(hasSecure ? View.GONE : View.VISIBLE);
        if (!hasSecure) {
            applyChipColors(binding.dashboard.chipPhoneSecurePerm, false, false);
        }

        if (adbWifiOn) {
            int port = nsdDiscovery.getDiscoveredPort(phoneIp);
            if (!phoneIp.isEmpty() && port > 0) {
                String endpoint = phoneIp + ":" + port;
                binding.dashboard.textPhoneAdbEndpoint.setText(
                        getString(R.string.remote_adb_on_endpoint, endpoint));
                renderAdbConnectPill(
                        binding.dashboard.layoutPhoneAdbConnectRow,
                        binding.dashboard.textPhoneAdbConnectCmd,
                        binding.dashboard.btnCopyPhoneAdbConnect,
                        endpoint);
            } else {
                binding.dashboard.textPhoneAdbEndpoint.setText(R.string.remote_adb_waiting_port);
                renderAdbConnectPill(
                        binding.dashboard.layoutPhoneAdbConnectRow,
                        binding.dashboard.textPhoneAdbConnectCmd,
                        binding.dashboard.btnCopyPhoneAdbConnect,
                        "");
            }
        } else {
            binding.dashboard.textPhoneAdbEndpoint.setText(
                    phoneIp.isEmpty() ? getString(R.string.remote_adb_off) : getString(R.string.remote_wifi_connected_ip, phoneIp));
            renderAdbConnectPill(
                    binding.dashboard.layoutPhoneAdbConnectRow,
                    binding.dashboard.textPhoneAdbConnectCmd,
                    binding.dashboard.btnCopyPhoneAdbConnect,
                    "");
        }

        renderAgentControlSection(adbWifiOn);
    }

    private void renderAgentControlSection(boolean phoneAdbWifiOn) {
        mainHandler.removeCallbacks(agentLeaseTicker);
        WatchAgentLeaseStore.LeaseSnapshot lease = WatchAgentLeaseStore.getSnapshot(this);
        boolean agentEnabled = lease.agentControlEnabled;

        updatingAgentSwitch = true;
        try {
            binding.dashboard.switchAgentControl.setChecked(agentEnabled);
        } finally {
            updatingAgentSwitch = false;
        }

        boolean endpointReady = agentEnabled && phoneAdbWifiOn;
        binding.dashboard.layoutAgentEndpointRow.setAlpha(endpointReady ? 1.0f : 0.45f);
        binding.dashboard.btnCopyAgentEndpoint.setEnabled(agentEnabled);

        if (!agentEnabled) {
            binding.dashboard.textAgentControlStatus.setText(R.string.phone_agent_control_off);
        } else if (!phoneAdbWifiOn) {
            binding.dashboard.textAgentControlStatus.setText(R.string.phone_agent_control_waiting_adb);
        } else if (lease.leaseActive && lease.activatedByAgent) {
            long remSec = lease.getRemainingSeconds();
            String formatted = String.format(java.util.Locale.US, "%d:%02d", remSec / 60L, remSec % 60L);
            binding.dashboard.textAgentControlStatus.setText(
                    getString(R.string.phone_agent_control_active_lease, formatted));
            if (remSec > 0L) {
                mainHandler.postDelayed(agentLeaseTicker, 1_000L);
            }
        } else {
            binding.dashboard.textAgentControlStatus.setText(R.string.phone_agent_control_ready);
        }
    }

    private void renderStagedPackage() {
        if (stagedPackage == null) {
            binding.dashboard.layoutEmptyPicker.setVisibility(View.VISIBLE);
            binding.dashboard.layoutStagedPackage.setVisibility(View.GONE);
            return;
        }

        binding.dashboard.layoutEmptyPicker.setVisibility(View.GONE);
        binding.dashboard.layoutStagedPackage.setVisibility(View.VISIBLE);

        TransferMetadata meta = stagedPackage.metadata;
        binding.dashboard.textAppLabel.setText(meta.appLabel.isEmpty() ? meta.fileName : meta.appLabel);
        binding.dashboard.textPackageName.setText(meta.packageName);
        if (stagedPackage.icon != null) {
            binding.dashboard.imageAppIcon.setImageDrawable(stagedPackage.icon);
        } else {
            binding.dashboard.imageAppIcon.setImageResource(R.drawable.ic_apk);
        }

        String sizeStr = FormatUtils.formatBytes(meta.totalBytes);
        if (meta.splitCount > 1) {
            binding.dashboard.textPackageMeta.setText(getString(
                    R.string.package_meta_splits, sizeStr, meta.versionName, meta.versionCode, meta.splitCount));
        } else {
            binding.dashboard.textPackageMeta.setText(getString(
                    R.string.package_meta_single, sizeStr, meta.versionName, meta.versionCode));
        }

        updateInstallActionBadge(meta);
        updateTransferControls(TransferStateBus.getInstance().getSnapshot());
    }

    private void updateInstallActionBadge(TransferMetadata meta) {
        WatchStatus status = watchSnapshot != null ? watchSnapshot.watchStatus : null;
        if (status != null && !status.canInstall) {
            binding.dashboard.textInstallActionBadge.setText(R.string.badge_watch_perm_warn);
            binding.dashboard.textInstallActionBadge.setTextColor(
                    ContextCompat.getColor(this, R.color.status_warning));
            return;
        }
        if (status != null && status.isTargetPackageInstalled()) {
            if (meta.versionCode > status.installedVersionCode) {
                binding.dashboard.textInstallActionBadge.setText(getString(
                        R.string.badge_update_install,
                        status.installedVersionName,
                        status.installedVersionCode,
                        meta.versionName,
                        meta.versionCode));
                binding.dashboard.textInstallActionBadge.setTextColor(
                        ContextCompat.getColor(this, R.color.status_success));
            } else if (meta.versionCode == status.installedVersionCode) {
                binding.dashboard.textInstallActionBadge.setText(getString(
                        R.string.badge_reinstall_same,
                        status.installedVersionName,
                        status.installedVersionCode));
                binding.dashboard.textInstallActionBadge.setTextColor(
                        ContextCompat.getColor(this, R.color.seed_primary));
            } else {
                binding.dashboard.textInstallActionBadge.setText(getString(
                        R.string.badge_downgrade_warn,
                        status.installedVersionName,
                        status.installedVersionCode));
                binding.dashboard.textInstallActionBadge.setTextColor(
                        ContextCompat.getColor(this, R.color.status_warning));
            }
        } else {
            binding.dashboard.textInstallActionBadge.setText(R.string.badge_new_install);
            binding.dashboard.textInstallActionBadge.setTextColor(
                    ContextCompat.getColor(this, R.color.seed_primary));
        }
    }

    private void startSendToWatch() {
        if (stagedPackage == null) {
            return;
        }
        if (TransferStateBus.getInstance().getSnapshot().isBusy()) {
            return;
        }
        if (watchSnapshot == null || watchSnapshot.selectedNode == null || !watchSnapshot.watchAppInstalled) {
            Toast.makeText(this, R.string.toast_watch_not_ready, Toast.LENGTH_LONG).show();
            refreshWatchStatus();
            return;
        }
        if (watchSnapshot.watchStatus != null && watchSnapshot.watchStatus.busy) {
            Toast.makeText(this, R.string.toast_watch_busy, Toast.LENGTH_SHORT).show();
            return;
        }
        if (watchSnapshot.watchStatus != null && !watchSnapshot.watchStatus.canInstall) {
            pushScreen(Screen.SETUP_GUIDE);
            return;
        }
        boolean useWifi = binding.dashboard.toggleTransport.getCheckedButtonId() == R.id.btnTransportWifi;
        PhoneTransferService.startTransfer(
                this, watchSnapshot.selectedNode.getId(), stagedPackage, useWifi);
    }

    private void showWatchNodePicker(List<Node> nodes) {
        String[] labels = new String[nodes.size()];
        for (int i = 0; i < nodes.size(); i++) {
            labels[i] = nodes.get(i).getDisplayName();
        }
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.dialog_select_watch_title)
                .setItems(labels, (dialog, which) -> {
                    preferredNodeId = nodes.get(which).getId();
                    refreshWatchStatus();
                })
                .show();
    }

    private void showReorderCardsDialog() {
        View dialogView = getLayoutInflater().inflate(R.layout.dialog_reorder_cards, null);
        RecyclerView recycler = dialogView.findViewById(R.id.recyclerReorderCards);
        recycler.setLayoutManager(new LinearLayoutManager(this));

        final ItemTouchHelper[] touchHelperRef = new ItemTouchHelper[1];
        ReorderCardsAdapter adapter = new ReorderCardsAdapter(
                cardOrderRepo.getOrder(),
                viewHolder -> {
                    if (touchHelperRef[0] != null) {
                        touchHelperRef[0].startDrag(viewHolder);
                    }
                });

        ItemTouchHelper touchHelper = new ItemTouchHelper(new ItemTouchHelper.SimpleCallback(
                ItemTouchHelper.UP | ItemTouchHelper.DOWN, 0) {
            @Override
            public boolean onMove(@NonNull RecyclerView recyclerView,
                                  @NonNull RecyclerView.ViewHolder viewHolder,
                                  @NonNull RecyclerView.ViewHolder target) {
                int from = viewHolder.getBindingAdapterPosition();
                int to = target.getBindingAdapterPosition();
                return adapter.moveItem(from, to, false);
            }

            @Override
            public void onSwiped(@NonNull RecyclerView.ViewHolder viewHolder, int direction) {
            }

            @Override
            public void clearView(@NonNull RecyclerView recyclerView,
                                  @NonNull RecyclerView.ViewHolder viewHolder) {
                super.clearView(recyclerView, viewHolder);
                adapter.notifyArrowStatesChanged();
            }
        });
        touchHelperRef[0] = touchHelper;
        touchHelper.attachToRecyclerView(recycler);
        recycler.setAdapter(adapter);

        AlertDialog dialog = new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.reorder_cards_title)
                .setView(dialogView)
                .setNeutralButton(R.string.btn_reset_order, null)
                .setNegativeButton(R.string.btn_cancel, null)
                .setPositiveButton(R.string.btn_save_order, (d, which) -> {
                    cardOrderRepo.saveOrder(adapter.getOrderedIds());
                    applyDashboardCardOrder(true);
                    Toast.makeText(this, R.string.toast_card_order_saved, Toast.LENGTH_SHORT).show();
                })
                .create();
        dialog.show();
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(
                v -> adapter.setOrder(cardOrderRepo.getDefaultOrder()));
    }

    private void applyDashboardCardOrder(boolean animate) {
        android.view.ViewGroup container = binding.dashboard.layoutDashboardContainer;
        List<String> order = cardOrderRepo.getOrder();
        List<View> orderedViews = new ArrayList<>(order.size());
        for (String cardId : order) {
            View card = resolveDashboardCardView(cardId);
            if (card != null) {
                orderedViews.add(card);
            }
        }
        boolean alreadyOrdered = container.getChildCount() >= orderedViews.size();
        if (alreadyOrdered) {
            for (int i = 0; i < orderedViews.size(); i++) {
                if (container.getChildAt(i) != orderedViews.get(i)) {
                    alreadyOrdered = false;
                    break;
                }
            }
        }
        if (alreadyOrdered) {
            return;
        }
        if (animate) {
            TransitionManager.beginDelayedTransition(container);
        }
        for (View card : orderedViews) {
            container.removeView(card);
        }
        for (int i = 0; i < orderedViews.size(); i++) {
            container.addView(orderedViews.get(i), i);
        }
    }

    private View resolveDashboardCardView(String cardId) {
        switch (cardId) {
            case DashboardCardOrderRepository.CARD_PHONE_ADB:
                return binding.dashboard.cardPhoneAdb;
            case DashboardCardOrderRepository.CARD_WATCH_STATUS:
                return binding.dashboard.cardWatchStatus;
            case DashboardCardOrderRepository.CARD_PACKAGE_TRANSFER:
                return binding.dashboard.cardPackageTransfer;
            default:
                return null;
        }
    }

    private void reloadHistory() {
        List<InstallResult> list = historyRepo.getAll();
        historyAdapter.submitList(list);
        binding.dashboard.textHistoryEmpty.setVisibility(list.isEmpty() ? View.VISIBLE : View.GONE);
        binding.dashboard.btnClearHistory.setVisibility(list.isEmpty() ? View.GONE : View.VISIBLE);
    }

    private void bindHistoryDetail(InstallResult item) {
        if (item == null) {
            return;
        }
        String label = item.appLabel.isEmpty() ? item.packageName : item.appLabel;
        binding.historyDetail.textDetailAppLabel.setText(label);
        binding.historyDetail.textDetailPackageName.setText(item.packageName);
        binding.historyDetail.textDetailVersion.setText(getString(
                R.string.detail_version_format,
                item.versionName.isEmpty() ? "?" : item.versionName,
                item.versionCode));

        String formattedTime = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
                .format(new Date(item.timestampMs));
        binding.historyDetail.textDetailTimestamp.setText(formattedTime);

        if (item.success) {
            binding.historyDetail.textDetailStatusBadge.setText(R.string.status_short_success);
            binding.historyDetail.textDetailStatusBadge.setTextColor(
                    ContextCompat.getColor(this, R.color.status_success));
        } else {
            binding.historyDetail.textDetailStatusBadge.setText(R.string.status_short_failed);
            binding.historyDetail.textDetailStatusBadge.setTextColor(
                    ContextCompat.getColor(this, R.color.status_error));
        }

        String sysMsg = item.statusMessage.isEmpty()
                ? getString(R.string.detail_no_message)
                : item.statusMessage;
        binding.historyDetail.textDetailMessage.setText(
                getString(R.string.detail_status_code, item.statusCode, item.statusKey) + "\n" + sysMsg);
        binding.historyDetail.textDetailHint.setText(StatusStringResolver.describeStatus(this, item.statusKey));
    }

    @Override
    public void onTransferStateChanged(TransferStateBus.Snapshot snapshot) {
        updateTransferControls(snapshot);
    }

    private void updateTransferControls(TransferStateBus.Snapshot snapshot) {
        boolean busy = snapshot.isBusy();
        binding.dashboard.btnSendInstall.setEnabled(!busy);
        binding.dashboard.btnClearStaged.setEnabled(!busy);
        binding.dashboard.btnTransportWifi.setEnabled(!busy);
        binding.dashboard.btnTransportBt.setEnabled(!busy);
        binding.dashboard.btnSendInstall.setText(busy ? R.string.btn_sending : R.string.btn_send_install);

        if (!busy) {
            binding.dashboard.layoutTransferProgress.setVisibility(View.GONE);
            return;
        }

        binding.dashboard.layoutTransferProgress.setVisibility(View.VISIBLE);
        binding.dashboard.btnCancelTransfer.setVisibility(View.VISIBLE);

        switch (snapshot.phase) {
            case PREPARING_WIFI:
                binding.dashboard.progressTransfer.setIndeterminate(true);
                binding.dashboard.textTransferStage.setText(R.string.stage_preparing_wifi);
                binding.dashboard.textTransferPercent.setText("");
                break;
            case OPENING_CHANNEL:
                binding.dashboard.progressTransfer.setIndeterminate(true);
                binding.dashboard.textTransferStage.setText(R.string.stage_opening_channel);
                binding.dashboard.textTransferPercent.setText("");
                break;
            case SENDING_FILE:
            case WATCH_RECEIVING:
                binding.dashboard.progressTransfer.setIndeterminate(false);
                int pct = snapshot.getPercent();
                binding.dashboard.progressTransfer.setProgress(pct);
                if (snapshot.phase == TransferStateBus.Phase.SENDING_FILE) {
                    binding.dashboard.textTransferStage.setText(getString(
                            R.string.stage_sending_file,
                            FormatUtils.formatBytes(snapshot.bytesTransferred),
                            FormatUtils.formatBytes(snapshot.totalBytes)));
                } else {
                    binding.dashboard.textTransferStage.setText(R.string.stage_watch_receiving);
                }
                binding.dashboard.textTransferPercent.setText(pct + "%");
                break;
            case WATCH_INSTALLING:
                binding.dashboard.progressTransfer.setIndeterminate(true);
                binding.dashboard.textTransferStage.setText(R.string.stage_watch_installing);
                binding.dashboard.textTransferPercent.setText("");
                break;
            case PENDING_USER:
                binding.dashboard.progressTransfer.setIndeterminate(true);
                binding.dashboard.textTransferStage.setText(R.string.stage_pending_user);
                binding.dashboard.textTransferPercent.setText("");
                break;
        }
    }

    @Override
    public void onInstallCompleted(InstallResult result) {
        reloadHistory();
        refreshWatchStatus();

        if (selectedDetailItem != null && result.transferId.equals(selectedDetailItem.transferId)) {
            bindHistoryDetail(result);
        }

        String summary = StatusStringResolver.describeStatus(this, result.statusKey);
        if (!result.success && !result.statusMessage.isEmpty()
                && !WatchProtocol.STATUS_KEY_CANCELLED.equals(result.statusKey)) {
            summary = summary + " (" + result.statusMessage + ")";
        }
        Snackbar.make(binding.getRoot(), summary, Snackbar.LENGTH_LONG).show();
    }

    @Override
    public void onWatchTopologyChanged() {
        refreshWatchStatus();
    }
}
