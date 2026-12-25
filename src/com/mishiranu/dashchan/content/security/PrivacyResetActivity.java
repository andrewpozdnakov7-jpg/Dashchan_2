package com.mishiranu.dashchan.content.security;

import android.content.Intent;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import androidx.activity.ComponentActivity;
import androidx.activity.OnBackPressedCallback;
import com.mishiranu.dashchan.ui.MainNavigationIntent;
import com.mishiranu.dashchan.R;
import com.mishiranu.dashchan.ui.MainActivity;
import java.util.concurrent.atomic.AtomicBoolean;

/** A clean process with no initialized application stores or posting/download writers. */
public final class PrivacyResetActivity extends ComponentActivity {
	private final AtomicBoolean running = new AtomicBoolean();
	private TextView message;
	private android.widget.ScrollView scroll;
	private VaultProgressView transferScreen;
	private LinearLayout layout;
	private boolean launchReady;
	private volatile boolean transferCleanupFailed;
	private String launchToken;
	private volatile boolean resumed;
	private volatile int authorizationGeneration;
	private android.os.CancellationSignal recoveryCancellation;
	private BiometricAttempt recoveryBiometric;
	private EditText recoveryCredential;
	@Override protected void onResume() {
		super.onResume(); resumed = true;
		if (launchReady) openProfile();
	}
	@Override protected void onPause() {
		resumed = false; authorizationGeneration++;
		clearRecoveryCredential();
		android.os.CancellationSignal signal = recoveryCancellation; recoveryCancellation = null;
		BiometricAttempt attempt = recoveryBiometric; recoveryBiometric = null;
		if (signal != null) { signal.cancel(); running.set(false); }
		if (attempt != null) attempt.close();
		super.onPause();
	}
	@Override protected void onStop() {
		clearRecoveryCredential();
		super.onStop();
	}

	private void clearRecoveryCredential() {
		if (recoveryCredential != null) recoveryCredential.getText().clear();
	}

	private void resetRecoveryForm() {
		if (transferScreen != null) {
			transferScreen.dismiss();
			transferScreen = null;
		}
		clearRecoveryCredential();
		recoveryCredential = null;
		layout.removeAllViews();
		layout.addView(message);
	}

	private boolean authorized(int generation) {
		return resumed && generation == authorizationGeneration && !isDestroyed() && !isFinishing()
				&& getSystemService(android.os.PowerManager.class).isInteractive();
	}
	private final androidx.activity.result.ActivityResultLauncher<Intent> restoreFolder = registerForActivityResult(
			new androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult(), result -> {
		if (result.getResultCode() != RESULT_OK || result.getData() == null || result.getData().getData() == null) return;
		android.net.Uri selected = result.getData().getData();
		try {
			String expected = SecurityStore.update(this, s -> s.optBoolean("reset_pending") ? s.optString("reset_tree", null) : null);
			int required = Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION;
			if (expected == null || !expected.equals(selected.toString()) || (result.getData().getFlags() & required) != required) {
				message.setText(R.string.security_restore_same_folder); return;
			}
			getContentResolver().takePersistableUriPermission(selected, required);
			runCleanup();
		} catch (Exception e) { message.setText(R.string.security_downloads_failed); }
	});
	@Override protected void onCreate(Bundle state) {
		super.onCreate(state);
		AppSecurity.refreshCaptureWindow(this);
		getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
			@Override public void handleOnBackPressed() { moveTaskToBack(true); }
		});
		layout = new LinearLayout(this); layout.setOrientation(LinearLayout.VERTICAL); layout.setGravity(Gravity.CENTER);
		int padding = Math.round(24 * getResources().getDisplayMetrics().density);
		layout.setPadding(padding, padding, padding, padding);
		message = new TextView(this); message.setGravity(Gravity.CENTER);
		SecurityPresentation.message(message);
		layout.addView(message);
		scroll = new android.widget.ScrollView(this); scroll.setFillViewport(true);
		scroll.addView(layout, new android.widget.ScrollView.LayoutParams(-1, -2));
		SecurityPresentation.page(scroll);
		scroll.setOnApplyWindowInsetsListener((view, insets) -> {
			android.graphics.Insets safe = insets.getInsets(android.view.WindowInsets.Type.systemBars() | android.view.WindowInsets.Type.ime());
			view.setPadding(safe.left, safe.top, safe.right, safe.bottom); return insets;
		});
		setContentView(scroll);
		runCleanup();
	}

	// Only the visual opt-in crosses processes. No progress, credentials or profile
	// are read from the intent. Recovery always starts from the disk journal.
	private VaultProgress exitProgress() {
		VaultProgress progress = new VaultProgress(VaultProgress.Phase.CHECK);
		runOnUiThread(() -> {
			if (isDestroyed() || isFinishing()) return;
			transferScreen = new VaultProgressView(scroll, progress, true,
					getIntent().getBooleanExtra(VaultProgressView.EXTRA_MOTION, false));
			transferScreen.show();
		});
		return progress;
	}

	private void runCleanup() {
		if (!running.compareAndSet(false, true)) return;
		launchReady = false;
		resetRecoveryForm(); message.setText(R.string.security_opening);
		new Thread(() -> {
			try {
				// An unreadable startup record gates normal components, but is not evidence
				// that deletion was requested. Once readable, distinguish all three states.
				if (VaultExit.pending(this)) {
					runOnUiThread(() -> message.setText(R.string.vault_exit_finishing));
					if (VaultExit.needsCredential(this)) {
						try { VaultExit.clearInterruptedPlainCopy(this); }
						catch (java.io.IOException e) { transferCleanupFailed = true; throw e; }
						transferCleanupFailed = false;
						runOnUiThread(() -> showTransferCredential(0, 0));
						return;
					}
					VaultExit.finish(this, exitProgress());
				} else if (PrivacyReset.recoveryState(this) == PrivacyReset.RecoveryState.RESET_PENDING) {
					PrivacyReset.run(this);
				}
				try {
					VaultExit.discardAbandoned(this);
					transferCleanupFailed = false;
				} catch (java.io.IOException e) {
					transferCleanupFailed = true;
					throw e;
				}
				prepareLaunch();
			}
			catch (VaultExit.SpaceRequired e) { runOnUiThread(() -> failed(false, e.additionalBytes)); }
			catch (Exception e) { runOnUiThread(this::failed); }
			finally { running.set(false); }
		}, "privacy-reset").start();
	}

	private void prepareLaunch() throws java.io.IOException {
		if (VaultExit.pending(this) || PrivacyReset.recoveryState(this) == PrivacyReset.RecoveryState.RESET_PENDING) {
			throw new java.io.IOException("Profile cleanup is still pending");
		}
		// The old main process may have skipped initialization after a transient read
		// failure. Restart it cleanly, without deleting data or inventing an empty-profile receipt.
		// Process waiting and state I/O must never run on the input/UI thread.
		PrivacyReset.stopOtherProcesses(this);
		String token = PrivacyReset.launchToken(this);
		runOnUiThread(() -> {
			if (isDestroyed() || isFinishing()) return;
			launchToken = token; launchReady = true; openProfile();
		});
	}

	private void openProfile() {
		if (!resumed || !launchReady || isDestroyed() || isFinishing()) return;
		try {
			launchReady = false;
			Intent intent = MainNavigationIntent.create(this)
					.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
			// MainActivity revalidates expiry, boot, generation and RAM lease before
			// consuming a real receipt. A normal recovery never bypasses the main PIN.
			if (launchToken != null) intent.putExtra("empty_profile_token", launchToken);
			launchToken = null;
			startActivity(intent);
			finishAndRemoveTask();
		} catch (Exception e) { failed(); }
	}

	private void showTransferCredential(int error, long requestedSpace) {
		if (isDestroyed() || isFinishing()) return;
		resetRecoveryForm();
		if (requestedSpace > 0) showSpaceRequired(requestedSpace);
		else message.setText(error != 0 ? error : R.string.vault_exit_authenticate);
		try {
			boolean password = SecurityStore.usesPassword(this);
			EditText credential = new EditText(this);
			credential.setHint(password ? R.string.vault_enter_password : R.string.security_current_pin);
			if (password) AppLockActivity.configurePasswordInput(credential);
			else AppLockActivity.configurePinInput(credential);
			credential.setFilterTouchesWhenObscured(true);
			recoveryCredential = credential;
			SecurityPresentation.field(credential);
			SecurityPresentation.addControl(layout, credential);
			Button resume = new Button(this);
			resume.setText(R.string.vault_exit_retry_button);
			resume.setFilterTouchesWhenObscured(true);
			SecurityPresentation.action(resume, true);
			resume.setOnClickListener(v -> {
				if (!resumed || credential.length() == 0 || !running.compareAndSet(false, true)) return;
				char[] value = new char[credential.length()];
				credential.getText().getChars(0, value.length, value, 0);
				credential.setText("");
				resetRecoveryForm();
				message.setText(R.string.vault_exit_finishing);
				int generation = authorizationGeneration;
				new Thread(() -> {
					int retry = 0;
					long space = 0;
					VaultDiagnostics trace = new VaultDiagnostics(this, "exit_recovery");
					trace.start("confirm_credential");
					try {
						SecurityStore.Result result = SecurityStore.verify(this, value, true);
						if (result == SecurityStore.Result.PRIMARY && authorized(generation)) {
							trace.finish("ok", "");
							trace.start("resume_with_credential");
							ProfileVault.finishExit(this, value, () -> authorized(generation), exitProgress());
							trace.finish("ok", "");
							prepareLaunch();
						} else if (result == SecurityStore.Result.WAIT) retry = R.string.security_retry_later;
						else if (result != SecurityStore.Result.PRIMARY) retry = password
								? R.string.vault_password_wrong : R.string.security_wrong_pin;
						else retry = R.string.vault_exit_authenticate;
						if (retry != 0) trace.finish("credential_not_accepted", "");
					} catch (VaultExit.SpaceRequired e) {
						retry = R.string.vault_exit_retry;
						space = e.additionalBytes;
						trace.finish("insufficient_space", "additional_bytes=" + space);
					} catch (Exception e) {
						trace.failed(e);
						retry = R.string.vault_exit_retry;
					}
					finally {
						PinCredential.clear(value);
						running.set(false);
					}
					if (retry != 0) {
						int reason = retry;
						long additionalBytes = space;
						runOnUiThread(() -> retryVaultExit(reason, additionalBytes));
					}
				}, "vault-exit-recovery").start();
			});
			SecurityPresentation.addControl(layout, resume);
			addTransferCancel();
		} catch (java.io.IOException e) { failed(); }
	}

	private void retryVaultExit(int error, long space) {
		if (isDestroyed() || isFinishing()) return;
		try {
			if (VaultExit.needsCredential(this)) {
				showTransferCredential(error, space);
				return;
			}
			// Publication may have finished even if cleanup or launching failed.
			// Retry that phase without looking up the removed Vault key.
		} catch (java.io.IOException e) { /* The retry action will reread the recovery state. */ }
		failed(true, space);
	}

	private boolean addTransferCancel() throws java.io.IOException {
		if (!VaultExit.canCancel(this)) return false;
		Button cancel = new Button(this);
		cancel.setText(R.string.vault_exit_cancel);
		cancel.setFilterTouchesWhenObscured(true);
		SecurityPresentation.action(cancel, false);
		cancel.setOnClickListener(v -> {
			if (!running.compareAndSet(false, true)) return;
			new Thread(() -> {
				try {
					VaultExit.cancel(this);
					prepareLaunch();
				} catch (Exception e) { runOnUiThread(this::failed); }
				finally { running.set(false); }
			}, "vault-exit-cancel").start();
		});
		SecurityPresentation.addControl(layout, cancel);
		return true;
	}

	private void showSpaceRequired(long additionalBytes) {
		message.setText(getString(R.string.vault_exit_need_space,
				android.text.format.Formatter.formatFileSize(this, additionalBytes)));
	}

	private void failed() { failed(false, 0); }

	private void failed(boolean completingTransfer, long space) {
		if (isDestroyed()) return;
		resetRecoveryForm();
		boolean transfer = false;
		try {
			transfer = VaultExit.pending(this) || completingTransfer;
			message.setText(transferCleanupFailed ? R.string.vault_exit_cleanup_failed
					: completingTransfer ? R.string.vault_exit_retry_completion
							: transfer ? R.string.vault_exit_retry : R.string.security_reset_failed);
		} catch (java.io.IOException e) { message.setText(R.string.security_unavailable); }
		if (space > 0) showSpaceRequired(space);
		Button retry = new Button(this); retry.setText(transfer || transferCleanupFailed ? R.string.vault_exit_retry_button : R.string.security_retry_cleanup);
		SecurityPresentation.action(retry, true);
		retry.setOnClickListener(v -> runCleanup()); SecurityPresentation.addControl(layout, retry);
		try {
			if (addTransferCancel()) return;
			boolean externalOnly = SecurityStore.update(this, s -> s.optBoolean("reset_local_done") && s.has("reset_tree"));
			if (!externalOnly) return;
			message.setText(R.string.security_downloads_failed);
			Button restore = new Button(this); restore.setText(R.string.security_restore_folder_access);
			SecurityPresentation.action(restore, false);
			restore.setOnClickListener(v -> {
				try {
					String expected = SecurityStore.update(this, s -> s.optString("reset_tree", null));
					if (expected == null) return;
					restoreFolder.launch(new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
							.putExtra(android.provider.DocumentsContract.EXTRA_INITIAL_URI, android.net.Uri.parse(expected))
							.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION
									| Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION | Intent.FLAG_GRANT_PREFIX_URI_PERMISSION));
				} catch (Exception e) { message.setText(R.string.security_downloads_failed); }
			});
			SecurityPresentation.addControl(layout, restore);
			boolean biometricOnly = SecurityStore.authenticationMode(this) == AuthenticationPolicy.Mode.BIOMETRIC_ONLY;
			EditText pin = new EditText(this); pin.setHint(R.string.security_current_pin);
			boolean password = SecurityStore.usesPassword(this);
			if (password) {
				AppLockActivity.configurePasswordInput(pin);
				pin.setHint(R.string.vault_enter_password);
			} else AppLockActivity.configurePinInput(pin);
			SecurityPresentation.field(pin);
			if (!biometricOnly) {
				recoveryCredential = pin;
				SecurityPresentation.addControl(layout, pin);
			}
			Button skip = new Button(this); skip.setText(R.string.security_skip_downloads);
			SecurityPresentation.action(skip, false);
			skip.setFilterTouchesWhenObscured(true);
			skip.setOnClickListener(v -> {
				if (!resumed || (!biometricOnly && pin.length() == 0) || !running.compareAndSet(false, true)) return;
				if (biometricOnly) { authenticateRecoverySkip(); return; }
				char[] digits = new char[pin.length()]; pin.getText().getChars(0, digits.length, digits, 0); pin.setText("");
				int generation = authorizationGeneration;
				new Thread(() -> {
					try {
						SecurityStore.Result result = SecurityStore.verify(this, digits, true);
						if (result == SecurityStore.Result.PRIMARY) {
							PrivacyReset.skipExternalCleanup(this, () -> authorized(generation), null);
							PrivacyReset.complete(this, () -> authorized(generation));
							prepareLaunch();
						} else runOnUiThread(() -> pin.setError(getString(result == SecurityStore.Result.WAIT
								? R.string.security_retry_later : password ? R.string.vault_password_wrong : R.string.security_wrong_pin)));
					} catch (Exception e) { runOnUiThread(() -> pin.setError(getString(R.string.security_unavailable))); }
					finally { PinCredential.clear(digits); running.set(false); }
				}, "privacy-reset-recovery").start();
			});
			SecurityPresentation.addControl(layout, skip);
		} catch (Exception ignored) {}
	}
	private void authenticateRecoverySkip() {
		try {
			android.hardware.biometrics.BiometricManager manager = getSystemService(android.hardware.biometrics.BiometricManager.class);
			if (manager == null || manager.canAuthenticate(android.hardware.biometrics.BiometricManager.Authenticators.BIOMETRIC_STRONG)
					!= android.hardware.biometrics.BiometricManager.BIOMETRIC_SUCCESS) throw new java.io.IOException("Biometrics unavailable");
			final int generation = authorizationGeneration;
			final long lease = SecuritySessionProvider.generation(this);
			final BiometricAttempt attempt = BiometricAttempt.current(this);
			final android.os.CancellationSignal signal = new android.os.CancellationSignal();
			recoveryBiometric = attempt; recoveryCancellation = signal;
			new android.hardware.biometrics.BiometricPrompt.Builder(this)
					.setTitle(getString(R.string.security_skip_downloads))
					.setAllowedAuthenticators(android.hardware.biometrics.BiometricManager.Authenticators.BIOMETRIC_STRONG)
					.setNegativeButton(getString(android.R.string.cancel), getMainExecutor(), (dialog, which) -> {})
					.build().authenticate(new android.hardware.biometrics.BiometricPrompt.CryptoObject(attempt.mac), signal,
							getMainExecutor(), new android.hardware.biometrics.BiometricPrompt.AuthenticationCallback() {
						@Override public void onAuthenticationSucceeded(android.hardware.biometrics.BiometricPrompt.AuthenticationResult result) {
							if (recoveryBiometric != attempt || recoveryCancellation != signal) { attempt.close(); return; }
							recoveryBiometric = null; recoveryCancellation = null;
							try {
								if (!authorized(generation)) throw new java.io.IOException("Recovery authorization expired");
								attempt.verify(result.getCryptoObject());
								new Thread(() -> {
									try {
										PrivacyReset.skipExternalCleanup(PrivacyResetActivity.this, () -> authorized(generation)
												&& lease >= 0 && lease == SecuritySessionProvider.generation(PrivacyResetActivity.this), attempt);
										PrivacyReset.complete(PrivacyResetActivity.this, () -> authorized(generation));
										prepareLaunch();
									} catch (Exception e) { runOnUiThread(() -> message.setText(R.string.security_unavailable)); }
									finally { attempt.close(); running.set(false); }
								}, "privacy-reset-biometric-recovery").start();
							} catch (Exception e) {
								attempt.close(); running.set(false);
								if (authorized(generation)) message.setText(R.string.security_biometric_retry);
							}
						}
						@Override public void onAuthenticationError(int code, CharSequence error) {
							if (recoveryBiometric != attempt || recoveryCancellation != signal) { attempt.close(); return; }
							recoveryBiometric = null; recoveryCancellation = null; attempt.close(); running.set(false);
							if (authorized(generation)) message.setText(R.string.security_biometric_retry);
						}
					});
		} catch (Exception e) {
			android.os.CancellationSignal signal = recoveryCancellation; recoveryCancellation = null;
			BiometricAttempt attempt = recoveryBiometric; recoveryBiometric = null;
			if (signal != null) signal.cancel();
			if (attempt != null) attempt.close();
			running.set(false); message.setText(R.string.security_biometric_retry);
		}
	}
}
