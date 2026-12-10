package com.nitsutech.watchloader.ui;

import android.Manifest;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.view.View;

import androidx.activity.OnBackPressedCallback;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;

import com.nitsutech.watchloader.R;
import com.nitsutech.watchloader.common.FormatUtils;
import com.nitsutech.watchloader.common.InstallResult;
import com.nitsutech.watchloader.common.WatchProtocol;
import com.nitsutech.watchloader.common.WatchStatus;
import com.nitsutech.watchloader.databinding.ActivityWatchMainBinding;
import com.nitsutech.watchloader.wearable.WatchControlHandler;
import com.nitsutech.watchloader.wearable.WatchStateBus;
import com.nitsutech.watchloader.wearable.WatchTransferService;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Watch companion UI showing install permission status, ADB setup guide, live receive progress,
 * and pending PackageInstaller confirmation prompt.
 */
public class WatchMainActivity extends AppCompatActivity implements WatchStateBus.Listener {

    private static final String ACTION_LAUNCH_CONFIRM = "com.nitsutech.watchloader.ACTION_LAUNCH_CONFIRM";
    private static final String EXTRA_CONFIRM_INTENT = "confirm_intent";

    private enum Screen {
        MAIN,
        SETUP
    }

    private ActivityWatchMainBinding binding;
    private final ExecutorService statusExecutor = Executors.newSingleThreadExecutor();
    private final Deque<Screen> navStack = new ArrayDeque<>();
    private Intent lastAutoLaunchedConfirmIntent;
    private final ActivityResultLauncher<String> notificationPermissionLauncher =
            registerForActivityResult(new ActivityResultContracts.RequestPermission(), ignored -> {
            });
    private final OnBackPressedCallback backCallback = new OnBackPressedCallback(false) {
        @Override
        public void handleOnBackPressed() {
            if (navStack.size() > 1) {
                navStack.pop();
                renderCurrentScreen();
            }
        }
    };

    public static Intent buildConfirmLaunchIntent(Context context, Intent confirmIntent) {
        Intent intent = new Intent(context, WatchMainActivity.class);
        intent.setAction(ACTION_LAUNCH_CONFIRM);
        intent.putExtra(EXTRA_CONFIRM_INTENT, confirmIntent);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        return intent;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        binding = ActivityWatchMainBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());

        navStack.push(Screen.MAIN);
        getOnBackPressedDispatcher().addCallback(this, backCallback);

        binding.mainScreen.btnOpenAdbSetup.setOnClickListener(v -> pushScreen(Screen.SETUP));
        binding.mainScreen.btnShowSetupAlways.setOnClickListener(v -> pushScreen(Screen.SETUP));
        binding.mainScreen.btnRecheckPermission.setOnClickListener(v -> refreshPermissionBanner());
        binding.mainScreen.btnConfirmPendingInstall.setOnClickListener(v -> {
            Intent pending = WatchStateBus.getInstance().getSnapshot().pendingConfirmIntent;
            if (pending != null) {
                launchSystemConfirm(pending);
            }
        });
        binding.mainScreen.btnWearCancel.setOnClickListener(
                v -> WatchTransferService.cancelAllActive(this, null));

        binding.setupScreen.textWatchAdbCmd.setText(WatchProtocol.ADB_GRANT_ALL_CMD);
        binding.setupScreen.btnSetupOpenDebug.setOnClickListener(
                v -> WatchControlHandler.openWirelessDebuggingSettings(this));
        binding.setupScreen.btnSetupRecheck.setOnClickListener(v -> {
            if (getPackageManager().canRequestPackageInstalls()) {
                while (navStack.size() > 1) {
                    navStack.pop();
                }
                renderCurrentScreen();
            }
            refreshPermissionBanner();
        });
        binding.setupScreen.btnSetupBack.setOnClickListener(
                v -> getOnBackPressedDispatcher().onBackPressed());

        renderCurrentScreen();
        ensureNotificationPermission();
        handleConfirmLaunch(getIntent());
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
        handleConfirmLaunch(intent);
    }

    @Override
    protected void onStart() {
        super.onStart();
        WatchStateBus.getInstance().setUiInForeground(true);
        WatchStateBus.getInstance().addListener(this);
        refreshPermissionBanner();
    }

    @Override
    protected void onStop() {
        WatchStateBus.getInstance().setUiInForeground(false);
        WatchStateBus.getInstance().removeListener(this);
        super.onStop();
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
            current = Screen.MAIN;
        }
        binding.mainScreen.getRoot().setVisibility(current == Screen.MAIN ? View.VISIBLE : View.GONE);
        binding.setupScreen.getRoot().setVisibility(current == Screen.SETUP ? View.VISIBLE : View.GONE);
        backCallback.setEnabled(navStack.size() > 1);
    }

    private void refreshPermissionBanner() {
        boolean granted = getPackageManager().canRequestPackageInstalls();
        binding.mainScreen.layoutPermissionGate.setVisibility(granted ? View.GONE : View.VISIBLE);
        binding.mainScreen.layoutReadyCard.setVisibility(granted ? View.VISIBLE : View.GONE);
        binding.mainScreen.btnShowSetupAlways.setVisibility(granted ? View.VISIBLE : View.GONE);
        statusExecutor.execute(() -> {
            WatchStatus status = WatchControlHandler.buildStatus(this, "", true);
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) {
                    return;
                }
                if (status.adbWifiEnabled && !status.wifiIp.isEmpty() && status.adbWifiPort > 0) {
                    binding.mainScreen.textWearNetworkInfo.setText(
                            getString(R.string.wear_net_info_adb, status.wifiIp, status.adbWifiPort));
                } else if (status.wifiConnected && !status.wifiIp.isEmpty()) {
                    binding.mainScreen.textWearNetworkInfo.setText(
                            getString(R.string.wear_net_info_wifi, status.wifiIp));
                } else if (!status.hasWriteSecureSettings) {
                    binding.mainScreen.textWearNetworkInfo.setText(R.string.wear_net_info_secure_missing);
                } else {
                    binding.mainScreen.textWearNetworkInfo.setText(R.string.wear_net_info_no_wifi);
                }
            });
        });
    }

    @Override
    protected void onDestroy() {
        statusExecutor.shutdownNow();
        super.onDestroy();
    }

    private void handleConfirmLaunch(Intent intent) {
        if (intent == null || !ACTION_LAUNCH_CONFIRM.equals(intent.getAction())) {
            return;
        }
        Intent confirmIntent = getParcelableIntent(intent, EXTRA_CONFIRM_INTENT);
        if (confirmIntent == null) {
            confirmIntent = WatchStateBus.getInstance().getSnapshot().pendingConfirmIntent;
        }
        if (confirmIntent != null) {
            launchSystemConfirm(confirmIntent);
        }
    }

    @SuppressWarnings("deprecation")
    private Intent getParcelableIntent(Intent source, String key) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            return source.getParcelableExtra(key, Intent.class);
        }
        return source.getParcelableExtra(key);
    }

    private void launchSystemConfirm(Intent confirmIntent) {
        try {
            startActivity(confirmIntent);
        } catch (Exception ignored) {
        }
    }

    @Override
    public void onWatchStateChanged(WatchStateBus.Snapshot snapshot) {
        refreshPermissionBanner();

        switch (snapshot.stage) {
            case IDLE:
                lastAutoLaunchedConfirmIntent = null;
                binding.mainScreen.textWearStatusTitle.setText(R.string.wear_ready_title);
                binding.mainScreen.textWearStatusTitle.setTextColor(
                        ContextCompat.getColor(this, R.color.wear_success));
                binding.mainScreen.textWearStatusDetail.setText(R.string.wear_ready_subtitle);
                binding.mainScreen.progressWearTransfer.setVisibility(View.GONE);
                binding.mainScreen.textWearProgressPercent.setVisibility(View.GONE);
                binding.mainScreen.btnConfirmPendingInstall.setVisibility(View.GONE);
                binding.mainScreen.btnWearCancel.setVisibility(View.GONE);
                break;

            case RECEIVING:
                binding.mainScreen.textWearStatusTitle.setText(R.string.wear_receiving_title);
                binding.mainScreen.textWearStatusTitle.setTextColor(
                        ContextCompat.getColor(this, R.color.wear_primary));
                binding.mainScreen.textWearStatusDetail.setText(getString(
                        R.string.wear_receiving_detail,
                        snapshot.packageLabel,
                        FormatUtils.formatBytes(snapshot.bytesReceived),
                        FormatUtils.formatBytes(snapshot.totalBytes)));
                binding.mainScreen.progressWearTransfer.setVisibility(View.VISIBLE);
                binding.mainScreen.progressWearTransfer.setIndeterminate(false);
                int pct = snapshot.getPercent();
                binding.mainScreen.progressWearTransfer.setProgress(pct);
                binding.mainScreen.textWearProgressPercent.setVisibility(View.VISIBLE);
                binding.mainScreen.textWearProgressPercent.setText(pct + "%");
                binding.mainScreen.btnConfirmPendingInstall.setVisibility(View.GONE);
                binding.mainScreen.btnWearCancel.setVisibility(View.VISIBLE);
                break;

            case INSTALLING:
                binding.mainScreen.textWearStatusTitle.setText(R.string.wear_installing_title);
                binding.mainScreen.textWearStatusTitle.setTextColor(
                        ContextCompat.getColor(this, R.color.wear_primary));
                binding.mainScreen.textWearStatusDetail.setText(snapshot.packageLabel);
                binding.mainScreen.progressWearTransfer.setVisibility(View.VISIBLE);
                binding.mainScreen.progressWearTransfer.setIndeterminate(true);
                binding.mainScreen.textWearProgressPercent.setVisibility(View.GONE);
                binding.mainScreen.btnConfirmPendingInstall.setVisibility(View.GONE);
                binding.mainScreen.btnWearCancel.setVisibility(View.VISIBLE);
                break;

            case PENDING_USER:
                binding.mainScreen.textWearStatusTitle.setText(R.string.wear_pending_user_title);
                binding.mainScreen.textWearStatusTitle.setTextColor(
                        ContextCompat.getColor(this, R.color.wear_warning));
                binding.mainScreen.textWearStatusDetail.setText(
                        getString(R.string.wear_pending_user_detail, snapshot.packageLabel));
                binding.mainScreen.progressWearTransfer.setVisibility(View.GONE);
                binding.mainScreen.textWearProgressPercent.setVisibility(View.GONE);
                binding.mainScreen.btnConfirmPendingInstall.setVisibility(
                        snapshot.pendingConfirmIntent != null ? View.VISIBLE : View.GONE);
                binding.mainScreen.btnWearCancel.setVisibility(View.VISIBLE);
                if (snapshot.pendingConfirmIntent != null
                        && snapshot.pendingConfirmIntent != lastAutoLaunchedConfirmIntent) {
                    lastAutoLaunchedConfirmIntent = snapshot.pendingConfirmIntent;
                    launchSystemConfirm(snapshot.pendingConfirmIntent);
                }
                break;
        }

        InstallResult last = snapshot.lastResult;
        if (last == null) {
            binding.mainScreen.textLastInstallSummary.setVisibility(View.GONE);
        } else {
            binding.mainScreen.textLastInstallSummary.setVisibility(View.VISIBLE);
            String label = last.appLabel.isEmpty() ? last.packageName : last.appLabel;
            if (last.success) {
                binding.mainScreen.textLastInstallSummary.setText(
                        getString(R.string.wear_last_success, label));
                binding.mainScreen.textLastInstallSummary.setTextColor(
                        ContextCompat.getColor(this, R.color.wear_success));
            } else {
                binding.mainScreen.textLastInstallSummary.setText(
                        getString(R.string.wear_last_failed, last.statusKey));
                binding.mainScreen.textLastInstallSummary.setTextColor(
                        ContextCompat.getColor(this, R.color.wear_error));
            }
        }
    }

    @Override
    public void onConfirmationRequested(Intent confirmIntent) {
        if (confirmIntent != null) {
            lastAutoLaunchedConfirmIntent = confirmIntent;
            launchSystemConfirm(confirmIntent);
        }
    }
}
