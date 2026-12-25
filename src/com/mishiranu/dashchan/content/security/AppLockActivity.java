package com.mishiranu.dashchan.content.security;

import android.app.AlertDialog;
import android.content.Intent;
import android.hardware.biometrics.BiometricManager;
import android.hardware.biometrics.BiometricPrompt;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.text.InputType;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.TextView;
import androidx.activity.ComponentActivity;
import androidx.activity.OnBackPressedCallback;
import com.mishiranu.dashchan.R;
import com.mishiranu.dashchan.util.AndroidUtils;
import java.io.IOException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** PIN input is never written into Bundle, preferences, logs, autofill, or the clipboard. */
public final class AppLockActivity extends ComponentActivity {
	private static final String STATE_RESUME = "security.pending_resume";
	private static final String STATE_RESUME_PROFILE = "security.pending_resume_profile";
	private long resumeProfile = -1;
	public static final String PRIMARY = "primary";
	public static final String ADDITIONAL = "additional";
	public static final String REMOVE_ADDITIONAL = "remove_additional";
	public static final String PASSWORD = "vault_password";
	public static final String VAULT = "vault_enable";
	public static final String VAULT_EXIT = "vault_exit";
	private ProfileVault.Prepared vaultSetup;
	private boolean migrating;
	private VaultProgressView transferScreen;
	public static final String BIOMETRIC = "biometric";
	public static final String DISABLE = "disable";
	public static final String DOWNLOADS = "downloads";
	public static final String SCREENSHOTS = "screenshots";
	public static final String PIP_VIDEO = "pip_video";
	public static final String REAUTHENTICATION = "reauthentication";
	public static final String REPLY_NOTIFICATIONS = "reply_notifications";
	public static final String AUTHENTICATION_MODE = "authentication_mode";
	private enum Step { UNLOCK, AUTHORIZE, CHOOSE_MODE, NEW, CONFIRM }
	private final ExecutorService worker = Executors.newSingleThreadExecutor();
	private Step step;
	private String action;
	private EditText input;
	private TextView title, status;
	private Button submit, biometric, additional;
	private LockScreenForm form;
	private boolean pinPresentation, presentationFinishing, decoratedExit;
	private LockPresentationCompletion presentationCompletion;
	private Runnable presentationFallback;
	private AuthenticationPolicy.Mode pendingMode;
	private org.json.JSONObject pendingPrimary;
	private BiometricAttempt biometricAttempt;
	private boolean autoBiometricShown, additionalEntry;
	private char[] firstPin;
	private boolean busy;
	private volatile boolean resumed;
	private boolean failedClosed;
	private volatile int credentialSavedMessage;
	private boolean retryFailureOnResume;
	private volatile int authorizationGeneration;
	private volatile boolean credentialAuthorized, initialSetup;
	private volatile long authorizationLease = -1;
	private long authenticatedAt = -1;
	private CancellationSignal cancellation;
	private AlertDialog approvalDialog;
	static void configurePasswordInput(EditText input) {
		configurePinInput(input);
		input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
		input.setTransformationMethod(android.text.method.PasswordTransformationMethod.getInstance());
		input.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(64)});
		input.setShowSoftInputOnFocus(true);
		input.setImeOptions(android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
				| android.view.inputmethod.EditorInfo.IME_FLAG_NO_EXTRACT_UI);
	}
	static void configurePinInput(EditText input) {
		input.setSingleLine(true);
		input.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD);
		// setSingleLine may install its own transformation; password masking must win.
		input.setTransformationMethod(android.text.method.PasswordTransformationMethod.getInstance());
		input.setSaveEnabled(false); input.setFreezesText(false);
		input.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
		input.setFilterTouchesWhenObscured(true); input.setLongClickable(false);
		input.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(12)});
	}

	@Override protected void onCreate(Bundle state) {
		super.onCreate(state);
		AppSecurity.refreshCaptureWindow(this);
		getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
			@Override public void handleOnBackPressed() {
				if (action == null) moveTaskToBack(true); else finish();
			}
		});
		form = new LockScreenDesign(this);
		input = form.input; title = form.title; status = form.status;
		submit = form.submit; biometric = form.biometric; additional = form.additional;
		submit.setOnClickListener(v -> submit());
		biometric.setText(R.string.security_biometric);
		biometric.setOnClickListener(v -> {
			if (busy || presentationFinishing || failedClosed) return;
			if (step == Step.UNLOCK && pinPresentation && !additionalEntry) {
				pinPresentation = false; updatePrompt();
			}
			authenticateBiometric(enrollmentReady());
		});
		additional.setText(R.string.security_additional_pin_entry);
		additional.setOnClickListener(v -> {
			if (busy || presentationFinishing || failedClosed) return;
			cancelBiometric(); additionalEntry = true; pinPresentation = true; updatePrompt();
		});
		form.usePin.setOnClickListener(v -> {
			if (busy || presentationFinishing || failedClosed) return;
			try {
				AuthenticationPolicy.Mode mode = SecurityStore.authenticationMode(this);
				if (step != Step.UNLOCK || mode == null || !mode.pin) return;
				cancelBiometric(); autoBiometricShown = true; pinPresentation = true; updatePrompt();
			} catch (IOException e) { unavailable(); }
		});
		form.inputChanged = this::refreshControls;
		form.root.setOnApplyWindowInsetsListener((view, insets) -> {
			android.graphics.Insets safe = insets.getInsets(android.view.WindowInsets.Type.systemBars()
					| android.view.WindowInsets.Type.displayCutout() | android.view.WindowInsets.Type.ime());
			view.setPadding(safe.left, safe.top, safe.right, safe.bottom); return insets;
		});
		setContentView(form.root);
		action = getIntent().getStringExtra("security_action");
		try {
			if (PrivacyReset.requiresRecovery(this)) { startReset(); return; }
			if (action == null) {
				resumeProfile = ProfileGeneration.current(this);
				if (state != null) {
					if (state.getLong(STATE_RESUME_PROFILE, -1) == resumeProfile) {
						Intent pending = androidx.core.os.BundleCompat.getParcelable(state, STATE_RESUME, Intent.class);
						if (ownResume(pending)) setIntent(new Intent(getIntent()).putExtra("resume", pending));
					} else getIntent().removeExtra("resume");
				}
			}
			authorizationLease = SecuritySessionProvider.generation(this);
			boolean enabled = SecurityStore.enabled(this);
			if (VAULT_EXIT.equals(action) && (!ProfileVault.enabled() || ProfileVault.migrating())) { finish(); return; }
			if (PASSWORD.equals(action) && !ProfileVault.enabled() && !SecurityStore.usesPassword(this)) {
				finish(); return;
			}
			if (VAULT.equals(action) && (!com.mishiranu.dashchan.BuildConfig.ENABLE_EXPERIMENTAL_SECURITY_SETTINGS
					|| ProfileVault.enabled() || !enabled
					|| !SecurityStore.authenticationMode(this).pin)) { finish(); return; }
			if (ProfileVault.enabled() && (AUTHENTICATION_MODE.equals(action) || DISABLE.equals(action)
					|| BIOMETRIC.equals(action))) {
				approvalDialog = SecureDialogBuilder.lock(this).setTitle(R.string.vault_title)
						.setMessage(R.string.vault_mode_fixed).setPositiveButton(android.R.string.ok, (d, w) -> finish())
						.setOnCancelListener(d -> finish()).show();
				return;
			}
			initialSetup = !enabled && (PRIMARY.equals(action) || AUTHENTICATION_MODE.equals(action));
			if (action != null && (SecurityStore.locked(this) || !enabled && !initialSetup)) {
				finish(); return;
			}
			if (action == null && !SecurityStore.locked(this)) { complete(); return; }
			step = action == null ? Step.UNLOCK : enabled ? Step.AUTHORIZE
					: AUTHENTICATION_MODE.equals(action) ? Step.CHOOSE_MODE : Step.NEW;
			updatePrompt();
		} catch (IOException e) { unavailable(); }
	}

	private void updatePrompt() {
		if (failedClosed) return;
		AuthenticationPolicy.Mode mode;
		boolean hasAdditional;
		try {
			mode = SecurityStore.authenticationMode(this);
			hasAdditional = SecurityStore.update(this, s -> s.has("additional"));
			boolean password = step == Step.NEW || step == Step.CONFIRM ? PASSWORD.equals(action)
					: !additionalEntry && SecurityStore.usesPassword(this);
			if (form.passwordMode != password) {
				form.passwordMode = password;
				input.setText("");
				if (password) configurePasswordInput(input);
				else { configurePinInput(input); input.setShowSoftInputOnFocus(false); }
			}
		} catch (IOException e) { unavailable(); return; }
		boolean bioOnly = mode == AuthenticationPolicy.Mode.BIOMETRIC_ONLY;
		int prompt;
		if (step == Step.NEW) prompt = R.string.security_new_pin;
		else if (step == Step.CONFIRM) prompt = R.string.security_confirm_pin;
		else if (step == Step.CHOOSE_MODE) prompt = enrollmentReady()
				? R.string.security_confirm_biometric : R.string.security_authentication_mode;
		else if (bioOnly && !additionalEntry) prompt = R.string.security_confirm_biometric;
		else if (step == Step.AUTHORIZE) prompt = R.string.security_current_pin;
		else prompt = additionalEntry ? R.string.security_additional_pin_entry : R.string.security_enter_pin;
		input.setText("");
		boolean welcome = step == Step.UNLOCK && mode != null && mode.biometric && !additionalEntry
				&& !pinPresentation && (biometricAvailable() || bioOnly);
		boolean showPin = step == Step.NEW || step == Step.CONFIRM
				|| step == Step.UNLOCK && !welcome && (!bioOnly || additionalEntry) || step == Step.AUTHORIZE && !bioOnly;
		boolean showBiometric = enrollmentReady() || mode != null && mode.biometric
				&& (bioOnly || biometricAvailable())
				&& (step == Step.UNLOCK || step == Step.AUTHORIZE && bioOnly);
		int heading = step == Step.NEW && ADDITIONAL.equals(action) ? R.string.security_additional_pin : prompt;
		int description = step == Step.UNLOCK ? R.string.security_unlock : step == Step.AUTHORIZE
				? R.string.security_current_pin : prompt;
		int button = step == Step.UNLOCK ? R.string.security_unlock : android.R.string.ok;
		if (form.passwordMode) {
			heading = step == Step.NEW ? R.string.vault_new_password : step == Step.CONFIRM
					? R.string.vault_confirm_password : R.string.vault_enter_password;
			description = R.string.vault_password;
		}
		form.render(heading, description, button, showPin, showBiometric,
				step == Step.UNLOCK && bioOnly && hasAdditional && !additionalEntry, welcome, mode != null && mode.pin);
		if (bioOnly && !biometricAvailable() && !showPin) status.setText(R.string.security_biometric_retry);
		refreshControls();
	}
	private boolean biometricAvailable() {
		BiometricManager manager = getSystemService(BiometricManager.class);
		return manager != null && manager.canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG)
				== BiometricManager.BIOMETRIC_SUCCESS;
	}
	private boolean enrollmentReady() {
		return pendingMode != null && pendingMode.biometric && step == Step.CHOOSE_MODE;
	}

	private void submit() {
		if (failedClosed || busy || presentationFinishing || form.transitioning() || cancellation != null
				|| step == null || input.getVisibility() != View.VISIBLE) return;
		char[] pin = new char[input.length()]; input.getText().getChars(0, pin.length, pin, 0); input.setText("");
		boolean accept = form.passwordMode ? PinCredential.password(pin) || step == Step.UNLOCK && PinCredential.isValid(pin)
				: PinCredential.isValid(pin);
		if (!accept) {
			PinCredential.clear(pin);
			status.setText(form.passwordMode ? R.string.vault_password_hint : R.string.security_pin_hint);
			form.error(); return;
		}
		if (step == Step.NEW) {
			firstPin = pin; step = Step.CONFIRM; updatePrompt(); return;
		}
		if (step == Step.CONFIRM) {
			if (!java.util.Arrays.equals(firstPin, pin)) {
				PinCredential.clear(firstPin); firstPin = null; PinCredential.clear(pin);
				step = Step.NEW; updatePrompt(); status.setText(form.passwordMode ? R.string.vault_password_mismatch : R.string.security_pin_mismatch); form.error(); return;
			}
			PinCredential.clear(firstPin); firstPin = null;
			setBusy(true);
			int generation = authorizationGeneration;
			long session = authorizationLease;
			worker.execute(() -> {
				try {
					if (pendingMode != null) {
						org.json.JSONObject prepared = SecurityStore.preparePrimaryCredential(this, pin, () -> settingsAuthorized(generation));
						runOnUiThread(() -> {
							if (!settingsAuthorized(generation)) return;
							pendingPrimary = prepared;
							if (pendingMode.biometric) {
								step = Step.CHOOSE_MODE; setBusy(false); updatePrompt(); authenticateBiometric(true);
							} else commitMode(null);
						});
						return;
					}
					boolean promptForNewCredential = (PRIMARY.equals(action) || PASSWORD.equals(action))
							&& (ProfileVault.enabled() || SecurityStore.usesPassword(this));
					int savedMessage = PASSWORD.equals(action) ? R.string.vault_password_saved : R.string.vault_pin_saved;
					SecurityStore.setPin(this, pin, ADDITIONAL.equals(action), () -> settingsAuthorized(generation));
					if (promptForNewCredential) credentialSavedMessage = savedMessage;
					runOnUiThread(() -> {
						if (showFreshCredentialPrompt()) return;
						if (!canAccept(generation)) return;
						try { SecurityStore.authenticatedUnlock(this, session + 1); presentSuccess(false, true, this::complete); } catch (IOException e) { unavailable(); }
					});
				} catch (IOException e) { runOnUiThread(() -> {
					if (!canAccept(generation)) return;
					step = Step.NEW; updatePrompt(); status.setText(R.string.security_save_failed); form.error();
				}); }
				finally { PinCredential.clear(pin); finishBusy(generation); }
			});
			return;
		}
		setBusy(true);
		boolean authorize = step == Step.AUTHORIZE;
		int generation = authorizationGeneration;
		long session = SecuritySessionProvider.generation(this);
		worker.execute(() -> {
			try {
				SecurityStore.Result result = SecurityStore.verify(this, pin, authorize);
				ProfileVault.Prepared staged = null;
				if (result == SecurityStore.Result.PRIMARY && (VAULT.equals(action) || !authorize && ProfileVault.enabled())) {
					try {
						staged = new ProfileVault.Prepared(this, pin, VAULT.equals(action));
					} catch (Exception error) { throw new IOException("Protected profile unavailable", error); }
				}
				final ProfileVault.Prepared prepared = staged;
				runOnUiThread(() -> {
					if (!canAccept(generation)) { if (prepared != null) prepared.close(); return; }
					try {
						if (prepared != null) {
							if (VAULT.equals(action)) {
								if (vaultSetup != null) vaultSetup.close();
								vaultSetup = prepared;
								confirmVault(generation, session);
							} else {
								try (ProfileVault.Prepared verified = prepared) {
									verified.publish(this, () -> validVaultLease(generation, session));
								}
								finishVault(generation, session, false);
							}
							return;
						}
						if (result == SecurityStore.Result.ADDITIONAL) {
							String currentTree = com.mishiranu.dashchan.content.Preferences.PREFERENCES.getString("download_uri_tree", null);
							SecurityStore.authorizedUpdate(this, () -> canAccept(generation)
									&& session >= 0 && session == SecuritySessionProvider.generation(this), s -> {
								String approved = PrivacyResetPolicy.approvedDownloadTarget(s.optString("delete_downloads_uri", null), currentTree);
								if (approved != null) s.put("reset_tree", approved);
								else s.remove("reset_tree");
								s.put("profile_generation", s.optLong("profile_generation") + 1);
								s.put("unlocked", false).put("reset_pending", true).remove("reset_local_done");
								return null;
							});
							ProfileVault.close();
							startReset();
						} else if (result == SecurityStore.Result.PRIMARY) {
							authenticatedAt = android.os.SystemClock.elapsedRealtime();
							if (authorize) {
								// Verification alone does not reopen the RAM session after Home/screen-off.
								// Grant only the exact lease captured before this fresh PRIMARY verification.
								SecurityStore.restoreSettingsSession(this, session);
								authorizationLease = session; presentSuccess(false, false, this::authorized);
							}
							else { SecurityStore.authenticatedUnlock(this, session); presentSuccess(false, true, this::complete); }
						} else {
							status.setText(result == SecurityStore.Result.WAIT ? R.string.security_retry_later : form.passwordMode ? R.string.vault_password_wrong : R.string.security_wrong_pin);
							form.error();
						}
					} catch (IOException e) { unavailable(); }
				});
			} catch (IOException e) { runOnUiThread(() -> { if (canAccept(generation)) unavailable(); }); }
			finally { PinCredential.clear(pin); finishBusy(generation); }
		});
	}

	private boolean validVaultLease(int generation, long session) {
		return canAccept(generation) && session >= 0 && session == SecuritySessionProvider.generation(this);
	}
	private void confirmVault(int generation, long session) throws IOException {
		boolean biometric = SecurityStore.authenticationMode(this).biometric;
		approvalDialog = SecureDialogBuilder.lock(this).setTitle(R.string.vault_title)
				.setMessage(getString(R.string.vault_warning) + "\n\n" + getString(R.string.vault_reset)
						+ "\n\n" + getString(R.string.vault_scope)
						+ "\n\n" + getString(R.string.vault_scope_metadata))
				.setNegativeButton(android.R.string.cancel, (d, w) -> finish())
				.setOnCancelListener(d -> finish())
				.setPositiveButton(R.string.vault_enable, (d, w) -> {
					if (!validVaultLease(generation, session) || vaultSetup == null) { finish(); return; }
					if (biometric) { setBusy(false); authenticateBiometric(false); }
					else installVault(generation, session, null);
				}).show();
	}
	private void installVault(int generation, long session, BiometricAttempt biometric) {
		VaultDiagnostics trace = new VaultDiagnostics(this, "enable_vault");
		trace.start("prepare_profile");
		try (ProfileVault.Prepared prepared = vaultSetup) {
			vaultSetup = null;
			if (prepared == null || !validVaultLease(generation, session)) throw new IOException("Stale approval");
			if (biometric != null) prepared.bindBiometric(this, biometric);
			prepared.publish(this, () -> validVaultLease(generation, session));
			trace.finish("ok", "");
			finishVault(generation, session, false);
		} catch (Exception error) {
			trace.failed(error);
			ProfileVault.close();
			unavailable();
		}
	}
	private android.view.Window migrationWindow;
	boolean ownsMigrationWindow(android.view.Window window) {
		return window == migrationWindow && migrating && resumed && !isFinishing() && ProfileVault.available();
	}
	private void migrationDialog(android.app.AlertDialog.Builder builder) {
		if (!resumed || isFinishing()) return;
		approvalDialog = builder.setCancelable(false).create();
		android.view.Window window = approvalDialog.getWindow();
		migrationWindow = window;
		window.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE);
		approvalDialog.setOnDismissListener(d -> { if (migrationWindow == window) migrationWindow = null; });
		approvalDialog.show();
		// Reports contain private paths. Do not retain an unattended decision indefinitely.
		status.postDelayed(() -> {
			if (migrationWindow == window && migrating) {
				approvalDialog.dismiss();
				ProfileVault.close();
				migrating = false;
				finish();
			}
		}, 60000L);
	}
	private void finishVault(int generation, long session, boolean biometric) {
		Runnable granted = () -> {
			if (!validVaultLease(generation, session)) { ProfileVault.close(); unavailable(); return; }
			try {
				SecurityStore.authenticatedUnlock(this, session);
				if (SecurityStore.locked(this)) throw new IOException("Protected profile locked");
				com.mishiranu.dashchan.content.database.CommonDatabase.getInstance().getHistory().onVaultUnlocked();
				migrating = false;
				presentSuccess(biometric, true, this::complete);
			} catch (IOException e) { ProfileVault.close(); unavailable(); }
		};
		if (!ProfileVault.migrating()) { granted.run(); return; }
		migrating = true;
		setBusy(true);
		try {
			VaultKeys.Session lease = ProfileVault.require();
			if (VAULT.equals(action)) runMigration(generation, session, lease, granted, null);
			else offerMigration(generation, session, lease, granted, null, 0);
		} catch (IOException e) { ProfileVault.close(); unavailable(); }
	}
	private void offerMigration(int generation, long session, VaultKeys.Session lease, Runnable granted,
			VaultImport.Report report, int offset) {
		if (!validVaultLease(generation, session)) { unavailable(); return; }
		boolean done = !ProfileVault.migrating();
		String message = done ? "" : getString(switch (ProfileVault.stage()) {
			case 0 -> R.string.vault_pending_sql;
			case 1 -> R.string.vault_pending_media;
			case 2 -> R.string.vault_pending_archive;
			case 3 -> R.string.vault_pending_work_files;
			case 4 -> R.string.vault_pending_session;
			default -> R.string.vault_pending_history;
		}) + "\n\n" + getString(R.string.vault_restricted);
		if (report != null) message += (done ? "" : "\n\n") + report.page(this, offset);
		else if (done) message = getString(R.string.vault_history_moved);
		android.app.AlertDialog.Builder builder = SecureDialogBuilder.lock(this)
				.setTitle(done ? R.string.vault_report : R.string.vault_pending).setMessage(message);
		if (report != null && offset + 16 < report.items.size()) builder.setNeutralButton(R.string.vault_more,
				(d, w) -> offerMigration(generation, session, lease, granted, report, offset + 16));
		if (done) builder.setPositiveButton(android.R.string.ok, (d, w) -> granted.run());
		else {
			byte[] proposal = report != null ? report.proposedInventory : null;
			builder.setPositiveButton(proposal != null ? R.string.vault_inventory_accept : R.string.vault_retry,
					(d, w) -> runMigration(generation, session, lease, granted, proposal));
			builder.setNegativeButton(R.string.vault_defer, (d, w) -> {
				VaultDiagnostics trace = new VaultDiagnostics(this, "enable_vault");
				trace.start("limited_login");
				try {
					if (!validVaultLease(generation, session)) throw new IOException("Session expired");
					ProfileVault.defer(lease);
					trace.finish("deferred", "next_stage=" + (ProfileVault.stage() + 1));
					granted.run();
				} catch (IOException e) {
					trace.failed(e);
					ProfileVault.close();
					unavailable();
				}
			});
		}
		migrationDialog(builder);
	}
	private void showTransfer(VaultProgress progress, boolean decrypt) {
		hideTransfer();
		transferScreen = new VaultProgressView(form.root, progress, decrypt,
				com.mishiranu.dashchan.util.InterfaceMotion.isEnabled());
		transferScreen.show();
	}

	private void hideTransfer() {
		if (transferScreen != null) {
			transferScreen.dismiss();
			transferScreen = null;
		}
	}

	private void runMigration(int generation, long session, VaultKeys.Session lease, Runnable granted, byte[] confirmedProposal) {
		status.setText(R.string.vault_migrating);
		VaultImport.Report report = new VaultImport.Report();
		showTransfer(report.progress, false);
		worker.execute(() -> {
			boolean historyOnly = ProfileVault.stage() == ProfileVault.HISTORY_MIGRATION_STAGE;
			VaultDiagnostics trace = new VaultDiagnostics(this, "enable_vault");
			trace.start("start_or_resume");
			try {
				if (!validVaultLease(generation, session)) throw new IOException("Session expired");
				ProfileVault.migrate(this, lease, report, confirmedProposal, trace);
			} catch (IOException | RuntimeException e) {
				trace.failed(e);
				if (ProfileVault.stage() == 2) report.state = R.string.vault_tree_error;
			}
			runOnUiThread(() -> {
				if (!canAccept(generation)) return;
				hideTransfer();
				try {
					if (!validVaultLease(generation, session) || ProfileVault.require() != lease)
						throw new IOException("No migration session");
					status.setText(ProfileVault.migrating() ? R.string.vault_failed : R.string.vault_report);
					offerMigration(generation, session, lease, granted, historyOnly ? null : report, 0);
				} catch (IOException e) { ProfileVault.close(); unavailable(); }
			});
		});
	}

	private void confirmVaultExit(int generation, boolean includeMediaCache) {
		String warning = getString(includeMediaCache ? R.string.vault_exit_warning : R.string.vault_exit_cache_warning);
		if (!com.mishiranu.dashchan.BuildConfig.ENABLE_EXPERIMENTAL_SECURITY_SETTINGS) {
			warning += "\n\n" + getString(R.string.vault_exit_default_retention);
		}
		approvalDialog = SecureDialogBuilder.lock(this).setTitle(R.string.vault_exit_action)
				.setMessage(warning)
				.setNegativeButton(android.R.string.cancel, (d, w) -> finish())
				.setOnCancelListener(d -> finish())
				.setPositiveButton(includeMediaCache ? R.string.vault_exit_action : R.string.vault_exit_without_cache, (d, w) -> {
					if (!settingsAuthorized(generation)) return;
					setBusy(true);
					migrating = true;
					status.setText(R.string.vault_exit_copying);
					VaultProgress progress = new VaultProgress(VaultProgress.Phase.SNAPSHOT);
					showTransfer(progress, true);
					worker.execute(() -> {
						try {
							ProfileVault.stageExit(this, includeMediaCache, () -> settingsAuthorized(generation), progress);
							runOnUiThread(this::startReset);
						} catch (Exception e) {
							runOnUiThread(() -> {
								if (PrivacyReset.requiresRecovery(this)) { startReset(); return; }
								if (!canAccept(generation)) return;
								hideTransfer();
								migrating = false;
								setBusy(false);
								if (includeMediaCache && e instanceof VaultExit.MediaStageFailure && settingsAuthorized(generation)) {
									confirmVaultExit(generation, false);
								} else if (e instanceof VaultExit.SpaceRequired shortage) {
									status.setText(getString(R.string.vault_exit_prepare_space,
											android.text.format.Formatter.formatFileSize(this, shortage.additionalBytes)));
								} else status.setText(R.string.vault_exit_failed);
							});
						}
					});
				}).show();
	}

	private void authorized() {
		if (isFinishing() || isDestroyed()) return;
		credentialAuthorized = true;
		final int generation = authorizationGeneration;
		if (AUTHENTICATION_MODE.equals(action)) { chooseMode(); }
		else if (PRIMARY.equals(action) || PASSWORD.equals(action)) {
			try {
				if (SecurityStore.authenticationMode(this) == AuthenticationPolicy.Mode.BIOMETRIC_ONLY) chooseMode();
				else { step = Step.NEW; updatePrompt(); }
			} catch (IOException e) { unavailable(); }
		}
		else if (VAULT_EXIT.equals(action)) { confirmVaultExit(generation, true); }
		else if (ADDITIONAL.equals(action)) {
			approvalDialog = SecureDialogBuilder.lock(this).setTitle(R.string.security_additional_pin)
					.setMessage(ProfileVault.enabled() ? getString(R.string.security_delete_warning) + "\n\n" + getString(R.string.vault_reset) : getString(R.string.security_delete_warning))
					.setPositiveButton(R.string.security_understand, (d, w) -> {
						if (!settingsAuthorized(generation)) return;
						step = Step.NEW; updatePrompt();
					})
					.setNegativeButton(android.R.string.cancel, (d, w) -> finish())
					.setOnCancelListener(d -> finish()).show();
		} else if (BIOMETRIC.equals(action)) {
			chooseMode(); // Compatibility for an older restored settings destination.
		} else if (DOWNLOADS.equals(action)) {
			configureDownloads();
		} else if (SCREENSHOTS.equals(action)) {
			configureScreenshots();
		} else if (PIP_VIDEO.equals(action)) {
			if (!settingsAuthorized(generation)) return;
			try {
				SecurityStore.setHidePipVideo(this, !SecurityStore.hidePipVideo(this),
						() -> settingsAuthorized(generation));
				complete();
			} catch (IOException e) { unavailable(); }
		} else if (REPLY_NOTIFICATIONS.equals(action)) {
			configureReplyNotifications();
		} else if (REAUTHENTICATION.equals(action)) {
			configureReauthentication();
		} else if (DISABLE.equals(action) || REMOVE_ADDITIONAL.equals(action)) {
			try {
				settingsUpdate(s -> {
					if (DISABLE.equals(action)) {
						SecurityStore.clearProtectionConfiguration(s);
					} else {
						s.remove("additional");
						s.remove("delete_downloads_uri"); s.remove("delete_downloads_label");
					}
					return null;
				});
				complete();
			} catch (IOException e) { unavailable(); }
		} else finish();
	}
	public static int modeTitle(AuthenticationPolicy.Mode mode, boolean password) {
		if (mode != null && mode.pin && password) {
			return mode.biometric ? R.string.vault_password_bio : R.string.vault_password;
		}
		return mode == AuthenticationPolicy.Mode.PIN_ONLY ? R.string.security_mode_pin
				: mode == AuthenticationPolicy.Mode.BIOMETRIC_ONLY ? R.string.security_mode_biometric
				: mode == AuthenticationPolicy.Mode.PIN_OR_BIOMETRIC ? R.string.security_mode_pin_biometric
				: R.string.security_disabled;
	}
	private void chooseMode() {
		try {
			record SignIn(AuthenticationPolicy.Mode mode, boolean password) {}
			SignIn signIn = SecurityStore.update(this, s -> new SignIn(
					SecurityStore.authenticationMode(s), SecurityStore.hasPassword(s)));
			AuthenticationPolicy.Mode current = signIn.mode();
			AuthenticationPolicy.Mode[] modes = AuthenticationPolicy.Mode.values();
			String[] labels = new String[modes.length];
			for (int i = 0; i < modes.length; i++) labels[i] = getString(modeTitle(modes[i], signIn.password()));
			final int generation = authorizationGeneration;
			approvalDialog = SecureDialogBuilder.lock(this).setTitle(R.string.security_authentication_mode)
					.setSingleChoiceItems(labels, current != null ? current.ordinal() : -1, (dialog, which) -> {
						if (!settingsAuthorized(generation) || which < 0 || which >= modes.length) return;
						dialog.dismiss(); approvalDialog = null;
						if (modes[which] == current) { complete(); return; }
						pendingMode = modes[which]; pendingPrimary = null;
						if (pendingMode == AuthenticationPolicy.Mode.BIOMETRIC_ONLY) {
							approvalDialog = SecureDialogBuilder.lock(this).setTitle(R.string.security_mode_biometric)
									.setMessage(R.string.security_biometric_only_warning)
									.setPositiveButton(R.string.security_understand, (d, w) -> {
										if (settingsAuthorized(generation)) beginModeSetup();
									}).setNegativeButton(android.R.string.cancel, (d, w) -> finish())
									.setOnCancelListener(d -> finish()).show();
						} else beginModeSetup();
					}).setNegativeButton(android.R.string.cancel, (dialog, which) -> finish())
					.setOnCancelListener(dialog -> finish()).show();
		} catch (IOException e) { unavailable(); }
	}
	private void beginModeSetup() {
		try {
			if (pendingMode.pin && !SecurityStore.update(this, s -> s.has("primary"))) {
				step = Step.NEW; updatePrompt();
			} else if (pendingMode.biometric) {
				step = Step.CHOOSE_MODE; updatePrompt(); authenticateBiometric(true);
			} else commitMode(null);
		} catch (IOException e) { unavailable(); }
	}
	private void commitMode(BiometricAttempt proof) {
		int generation = authorizationGeneration;
		try {
			long lease = authorizationLease;
			SecurityStore.commitAuthenticationMode(this, pendingMode, pendingPrimary, proof, () -> settingsAuthorized(generation));
			if (!canAccept(generation)) return;
			SecurityStore.authenticatedUnlock(this, lease + 1,
					authenticatedAt >= 0 ? authenticatedAt : android.os.SystemClock.elapsedRealtime());
			pendingPrimary = null; pendingMode = null; presentSuccess(false, true, this::complete);
		} catch (IOException e) { unavailable(); }
	}

	private void configureDownloads() {
		try {
			if (!SecurityStore.update(this, s -> s.has("additional"))) {
				status.setText(R.string.security_need_additional); return;
			}
			String approved = SecurityStore.update(this, s -> s.optString("delete_downloads_uri", null));
			if (approved != null) {
				settingsUpdate(s -> { s.remove("delete_downloads_uri"); s.remove("delete_downloads_label"); return null; });
				complete(); return;
			}
			final int generation = authorizationGeneration;
			setBusy(true);
			worker.execute(() -> {
			try {
				// A removable storage provider may stall: never query it on the input thread.
				android.net.Uri tree = com.mishiranu.dashchan.content.Preferences.getDownloadUriTree(this);
				String description = DownloadTreeCleanup.describe(this, tree);
				runOnUiThread(() -> {
				if (!settingsAuthorized(generation)) return;
			approvalDialog = SecureDialogBuilder.lock(this).setTitle(R.string.security_delete_downloads)
					.setMessage(getString(R.string.security_downloads_warning) + "\n\n" + description)
					.setPositiveButton(R.string.security_understand, (d, w) -> {
						if (!settingsAuthorized(generation)) return;
						try {
							settingsUpdate(s -> { SecurityStateCodec.approveDownloadTarget(s, tree.toString(), description); return null; });
							complete();
						} catch (IOException e) { unavailable(); }
					}).setNegativeButton(android.R.string.cancel, (d, w) -> finish()).setOnCancelListener(d -> finish()).show();
				});
			} catch (IOException | RuntimeException e) {
				runOnUiThread(() -> { if (canAccept(generation)) status.setText(R.string.security_downloads_unavailable); });
			} finally { runOnUiThread(() -> setBusy(false)); }
			});
		} catch (IOException e) { status.setText(R.string.security_downloads_unavailable); }
	}

	private void configureScreenshots() {
		final int generation = authorizationGeneration;
		try {
			boolean allowed = SecurityStore.update(this, s -> s.optBoolean(SecurityStore.ALLOW_SCREENSHOTS, false));
			if (allowed) { saveScreenshots(false, generation); return; }
			approvalDialog = SecureDialogBuilder.lock(this).setTitle(R.string.security_allow_screenshots)
					.setMessage(ScreenCapturePolicy.designRelease(com.mishiranu.dashchan.BuildConfig.VERSION_NAME)
							? R.string.security_screenshots_design_warning : R.string.security_screenshots_warning)
					.setPositiveButton(R.string.security_understand, (d, w) -> saveScreenshots(true, generation))
					.setNegativeButton(android.R.string.cancel, (d, w) -> finish())
					.setOnCancelListener(d -> finish()).show();
		} catch (IOException e) { unavailable(); }
	}
	private void configureReauthentication() {
		final int generation = authorizationGeneration;
		try {
			int current = SecurityStore.update(this, s -> ReauthenticationPolicy.normalize(
					s.optInt(ReauthenticationPolicy.KEY, 0)));
			int[] minutes = ReauthenticationPolicy.choices();
			String[] labels = new String[minutes.length];
			for (int i = 0; i < minutes.length; i++) labels[i] = minutes[i] == 0
					? getString(R.string.security_reauthenticate_immediately)
					: getString(R.string.security_reauthenticate_minutes, minutes[i]);
			approvalDialog = SecureDialogBuilder.lock(this).setTitle(R.string.security_reauthentication)
					.setSingleChoiceItems(labels, ReauthenticationPolicy.indexOf(current), (dialog, which) -> {
						if (!settingsAuthorized(generation) || which < 0 || which >= minutes.length) return;
						try {
							if (minutes[which] != current) {
								settingsUpdate(s -> {
									if (SecurityStore.authenticationMode(s) == null || s.optBoolean("reset_pending")) throw new IOException("Interval unavailable");
									s.put(ReauthenticationPolicy.KEY, minutes[which]); return null;
								});
								// Changing the interval revoked the previous grant. Only this fresh
								// PRIMARY verification can create its replacement, at the original time.
								if (!canAccept(generation)) return;
								SecurityStore.authenticatedUnlock(this, authorizationLease + 1, authenticatedAt);
							}
							complete();
						} catch (IOException e) { unavailable(); }
					}).setNegativeButton(android.R.string.cancel, (dialog, which) -> finish())
					.setOnCancelListener(dialog -> finish()).show();
		} catch (IOException e) { unavailable(); }
	}

	private void configureReplyNotifications() {
		final int generation = authorizationGeneration;
		try {
			if (!SecurityStore.hideReplyTextInBackground(this)) {
				saveReplyNotifications(true, generation); return;
			}
			approvalDialog = SecureDialogBuilder.lock(this).setTitle(R.string.security_hide_reply_text)
					.setMessage(R.string.security_show_reply_text_warning)
					.setPositiveButton(R.string.security_understand, (d, w) -> saveReplyNotifications(false, generation))
					.setNegativeButton(android.R.string.cancel, (d, w) -> finish())
					.setOnCancelListener(d -> finish()).show();
		} catch (IOException e) { unavailable(); }
	}
	private void saveReplyNotifications(boolean hidden, int generation) {
		if (!settingsAuthorized(generation)) return;
		try {
			SecurityStore.setHideReplyTextInBackground(this, hidden, () -> settingsAuthorized(generation));
			complete();
		} catch (IOException e) { unavailable(); }
	}

	private void saveScreenshots(boolean allowed, int generation) {
		if (!settingsAuthorized(generation)) return;
		try {
			SecurityStore.setScreenshotsAllowed(this, allowed, () -> settingsAuthorized(generation));
			complete();
		} catch (IOException e) { unavailable(); }
	}

	private void authenticateBiometric(boolean enroll) {
		if (failedClosed || busy || presentationFinishing || cancellation != null || isFinishing()) return;
		BiometricManager manager = getSystemService(BiometricManager.class);
		if (manager == null || manager.canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG)
				!= BiometricManager.BIOMETRIC_SUCCESS) { status.setText(R.string.security_biometric_retry); return; }
		try {
			int generation = authorizationGeneration;
			long session = SecuritySessionProvider.generation(this);
			AuthenticationPolicy.Mode mode = SecurityStore.authenticationMode(this);
			if (enroll ? !enrollmentReady() || !settingsAuthorized(generation)
					: mode == null || !mode.biometric || !(step == Step.UNLOCK
					|| step == Step.AUTHORIZE && (mode == AuthenticationPolicy.Mode.BIOMETRIC_ONLY || vaultSetup != null))) return;
			final BiometricAttempt attempt = enroll ? BiometricAttempt.create(this) : BiometricAttempt.current(this);
			final CancellationSignal signal = new CancellationSignal();
			biometricAttempt = attempt; cancellation = signal;
			form.biometricStarted(); refreshControls();
			new BiometricPrompt.Builder(this).setTitle(getString(R.string.security_unlock))
					.setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG)
					.setNegativeButton(getString(android.R.string.cancel), getMainExecutor(), (d, w) -> {
						if (biometricAttempt != attempt || cancellation != signal) return;
						cancelBiometric();
						if (vaultSetup != null) { finish(); return; }
						if (canAccept(generation)) { status.setText(""); form.verifying(); }
					})
					.build().authenticate(new BiometricPrompt.CryptoObject(attempt.mac), signal, getMainExecutor(), new BiometricPrompt.AuthenticationCallback() {
						@Override public void onAuthenticationSucceeded(BiometricPrompt.AuthenticationResult result) {
							if (biometricAttempt != attempt || cancellation != signal) { attempt.close(); return; }
							cancellation = null; biometricAttempt = null;
							try {
								if (!canAccept(generation)) return;
								if (vaultSetup != null) {
									attempt.verifyVault(result.getCryptoObject(), vaultSetup.id());
									installVault(generation, session, attempt);
									return;
								}
								if (ProfileVault.enabled() && !enroll) {
									String id = SecurityStore.update(AppLockActivity.this, s -> s.getJSONObject(VaultKeys.FIELD).getString("id"));
									attempt.verifyVault(result.getCryptoObject(), id);
								} else attempt.verify(result.getCryptoObject());
								authenticatedAt = android.os.SystemClock.elapsedRealtime();
								if (enroll) { commitMode(attempt); return; }
								SecurityStore.authorizedUpdate(AppLockActivity.this, () -> canAccept(generation)
										&& session >= 0 && session == SecuritySessionProvider.generation(AppLockActivity.this), s -> {
									if (SecurityStore.authenticationMode(s) != mode || !attempt.matchesCurrent(AppLockActivity.this, s)
											|| s.optBoolean("reset_pending")) throw new IOException("Biometric authorization expired");
									return null;
								});
								if (ProfileVault.enabled()) {
									ProfileVault.biometric(AppLockActivity.this, attempt, () -> validVaultLease(generation, session));
									finishVault(generation, session, true);
									return;
								}
								if (step == Step.AUTHORIZE && mode == AuthenticationPolicy.Mode.BIOMETRIC_ONLY) {
									SecurityStore.restoreSettingsSession(AppLockActivity.this, session);
									authorizationLease = session; presentSuccess(false, false, AppLockActivity.this::authorized);
								} else { SecurityStore.authenticatedUnlock(AppLockActivity.this, session); presentSuccess(true, true, AppLockActivity.this::complete); }
							} catch (Exception e) { if (canAccept(generation)) status.setText(R.string.security_biometric_retry); }
							finally { attempt.close(); refreshControls(); }
						}
						@Override public void onAuthenticationError(int code, CharSequence message) {
							if (biometricAttempt != attempt || cancellation != signal) { attempt.close(); return; }
							cancellation = null; biometricAttempt = null; attempt.close();
							if (vaultSetup != null) { finish(); return; }
							if (canAccept(generation)) {
								boolean cancelled = code == BiometricPrompt.BIOMETRIC_ERROR_CANCELED
										|| code == BiometricPrompt.BIOMETRIC_ERROR_USER_CANCELED;
								status.setText(cancelled ? "" : getString(R.string.security_biometric_retry));
								form.verifying(); refreshControls();
							}
						}
					});
		} catch (Exception e) { cancelBiometric(); status.setText(R.string.security_biometric_retry); refreshControls(); }
	}
	private void cancelBiometric() {
		CancellationSignal signal = cancellation; cancellation = null;
		BiometricAttempt attempt = biometricAttempt; biometricAttempt = null;
		if (signal != null) signal.cancel();
		if (attempt != null) attempt.close();
		refreshControls();
	}

	/** Authorization has already succeeded. A cancelled decoration cannot authorize or navigate. */
	private void presentSuccess(boolean bio, boolean leaving, Runnable next) {
		if (ADDITIONAL.equals(action)) { next.run(); return; }
		cancelPresentation();
		final int generation = authorizationGeneration;
		final long lease = SecuritySessionProvider.generation(this);
		LockPresentationCompletion completion = new LockPresentationCompletion(() -> {
			presentationFinishing = false; presentationCompletion = null;
			if (presentationFallback != null) form.root.removeCallbacks(presentationFallback);
			presentationFallback = null;
			decoratedExit = leaving && form.customExit();
			next.run(); refreshControls();
		});
		presentationCompletion = completion; presentationFinishing = true; refreshControls();
		Runnable finish = () -> completion.finish(() -> {
			boolean current = canAccept(generation) && lease >= 0
					&& lease == SecuritySessionProvider.generation(this) && !SecurityStore.locked(this);
			if (!current && canAccept(generation)) unavailable();
			return current;
		});
		int duration = form.success(bio, leaving, finish);
		if (presentationCompletion == completion && duration > 0) {
			presentationFallback = finish; form.root.postDelayed(finish, duration);
		}
	}
	private void cancelPresentation() {
		if (presentationCompletion != null) presentationCompletion.cancel();
		presentationCompletion = null; presentationFinishing = false;
		if (form != null) {
			if (presentationFallback != null) form.root.removeCallbacks(presentationFallback);
			form.dispose();
		}
		presentationFallback = null;
	}

	@Override protected void onNewIntent(Intent intent) {
		super.onNewIntent(intent);
		// An incoming Share is an ordinary unlock, never a new settings approval.
		if (intent.hasExtra("security_action")) return;
		Intent resume = AndroidUtils.getParcelableExtra(intent, "resume", Intent.class);
		if (ownResume(resume)) {
			boolean retargeted = action != null;
			if (retargeted) {
				// The user left a settings confirmation for another app and shared a
				// file. Cancel that old operation/proof before handling the new request.
				authorizationGeneration++; credentialAuthorized = false; authenticatedAt = -1;
				cancelPresentation(); cancelBiometric();
				if (approvalDialog != null) approvalDialog.dismiss(); approvalDialog = null;
				pendingMode = null; pendingPrimary = null; initialSetup = false;
				PinCredential.clear(firstPin); firstPin = null; input.setText("");
				action = null; step = Step.UNLOCK; busy = false;
				autoBiometricShown = false; additionalEntry = false; pinPresentation = false;
			}
			setIntent(new Intent(intent));
			try { resumeProfile = ProfileGeneration.current(this); }
			catch (IOException e) { resumeProfile = -1; unavailable(); return; }
			if (retargeted) { updatePrompt(); refreshControls(); }
		}
	}
	private boolean ownResume(Intent resume) {
		return resume != null && resume.getComponent() != null
				&& getPackageName().equals(resume.getComponent().getPackageName());
	}
	@Override protected void onSaveInstanceState(Bundle state) {
		super.onSaveInstanceState(state);
		if (action == null) {
			state.putLong(STATE_RESUME_PROFILE, resumeProfile);
			Intent resume = AndroidUtils.getParcelableExtra(getIntent(), "resume", Intent.class);
			if (ownResume(resume)) state.putParcelable(STATE_RESUME, resume);
		}
		// No PIN, authentication proof or settings authorization is saved.
	}

	private boolean showFreshCredentialPrompt() {
		int message = credentialSavedMessage;
		if (message == 0) return false;
		if (!canAccept(authorizationGeneration)) return true;
		credentialSavedMessage = 0;
		try { resumeProfile = ProfileGeneration.current(this); }
		catch (IOException e) { unavailable(); return true; }
		ProfileVault.close();
		getIntent().removeExtra("security_action");
		action = null;
		step = Step.UNLOCK;
		credentialAuthorized = false;
		authenticatedAt = -1;
		authorizationGeneration++;
		authorizationLease = SecuritySessionProvider.generation(this);
		pinPresentation = true;
		autoBiometricShown = true;
		additionalEntry = false;
		setBusy(false);
		updatePrompt();
		if (!failedClosed) status.setText(message);
		AppSecurity.refresh();
		return true;
	}

	private void complete() {
		if (isFinishing() || isDestroyed()) return;
		AppSecurity.refresh();
		Intent resume = AndroidUtils.getParcelableExtra(getIntent(), "resume", Intent.class);
		boolean validResume = ownResume(resume) && ProfileGeneration.canWrite(this, resumeProfile);
		if (action == null && SecurityStore.locked(this)) { unavailable(); return; }
		getIntent().removeExtra("resume"); resumeProfile = -1;
		if (form != null) form.finish(this, validResume ? resume : null, decoratedExit);
		else finish();
	}

	private void startReset() {
		AppSecurity.refreshCaptureWindow(this);
		if (!isDestroyed()) startActivity(new Intent(this, PrivacyResetActivity.class)
				.putExtra(VaultProgressView.EXTRA_MOTION, transferScreen != null && transferScreen.allowsMotion())
				.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP));
	}

	private void unavailable() {
		hideTransfer();
		failedClosed = true;
		cancelPresentation(); cancelBiometric();
		AppSecurity.refreshCaptureWindow(this);
		status.setText(R.string.security_unavailable); submit.setEnabled(false); input.setEnabled(false);
		form.error();
		additional.setEnabled(false); biometric.setVisibility(View.GONE);
		refreshControls();
	}

	private void setBusy(boolean value) {
		busy = value;
		if (value && form != null) form.verifying();
		refreshControls();
	}
	private void finishBusy(int generation) {
		runOnUiThread(() -> {
			if (!isDestroyed() && generation == authorizationGeneration && !migrating) setBusy(false);
		});
	}
	private void refreshControls() {
		if (form != null && !isDestroyed()) form.available(resumed && !busy && !failedClosed
				&& !presentationFinishing && cancellation == null && !isFinishing());
	}

	private boolean canAccept(int generation) {
		return !failedClosed && resumed && generation == authorizationGeneration && !isFinishing() && !isDestroyed()
				&& getSystemService(android.os.PowerManager.class).isInteractive();
	}

	private boolean settingsAuthorized(int generation) {
		return canAccept(generation) && authorizationLease >= 0
				&& authorizationLease == SecuritySessionProvider.generation(this)
				&& (initialSetup || credentialAuthorized && SecuritySessionProvider.isUnlocked(this));
	}

	private <T> T settingsUpdate(SecurityStore.Change<T> change) throws IOException {
		int generation = authorizationGeneration;
		return SecurityStore.authorizedUpdate(this, () -> settingsAuthorized(generation), change);
	}

	@Override protected void onResume() {
		super.onResume(); resumed = true; decoratedExit = false;
		// Retry only after a real departure. A persistent storage/Keystore error
		// cannot create an automatic recreate loop or turn into an unlock.
		if (retryFailureOnResume) { retryFailureOnResume = false; recreate(); return; }
		if (showFreshCredentialPrompt()) return;
		if (initialSetup) {
			try {
				if (SecurityStore.enabled(this)) { initialSetup = false; credentialAuthorized = false; }
				else authorizationLease = SecuritySessionProvider.generation(this);
			} catch (IOException e) { unavailable(); return; }
		}
		if (action == null && !failedClosed && !SecurityStore.locked(this)) { complete(); return; }
		if (action != null && !initialSetup && (!credentialAuthorized || SecurityStore.locked(this)) && step != null) {
			PinCredential.clear(firstPin); firstPin = null;
			step = Step.AUTHORIZE; updatePrompt();
		}
		else if (step == Step.NEW || step == Step.UNLOCK) updatePrompt();
		if (initialSetup && AUTHENTICATION_MODE.equals(action) && pendingMode == null && approvalDialog == null) {
			step = Step.CHOOSE_MODE; updatePrompt(); chooseMode();
		}
		if (!autoBiometricShown && pendingMode == null && (step == Step.UNLOCK || step == Step.AUTHORIZE)) {
			try {
				AuthenticationPolicy.Mode mode = SecurityStore.authenticationMode(this);
				if (mode != null && mode.biometric && (step == Step.UNLOCK || mode == AuthenticationPolicy.Mode.BIOMETRIC_ONLY)) {
					autoBiometricShown = true;
					final int generation = authorizationGeneration;
					biometric.post(() -> { if (canAccept(generation)) authenticateBiometric(false); });
				}
			} catch (IOException e) { unavailable(); }
		}
		AppSecurity.refreshCaptureWindow(this);
		refreshControls();
	}

	@Override protected void onPause() {
		if (vaultSetup != null) { vaultSetup.close(); vaultSetup = null; }
		migrationWindow = null;
		hideTransfer();
		if (migrating) { ProfileVault.close(); migrating = false; }
		retryFailureOnResume = failedClosed;
		resumed = false; credentialAuthorized = false; authenticatedAt = -1; authorizationGeneration++; busy = false;
		cancelPresentation();
		autoBiometricShown = false; additionalEntry = false; pinPresentation = false; pendingMode = null; pendingPrimary = null;
		PinCredential.clear(firstPin); firstPin = null;
		if (step == Step.CONFIRM) step = Step.NEW;
		input.setText("");
		AppSecurity.refreshCaptureWindow(this);
		if (approvalDialog != null) approvalDialog.dismiss(); approvalDialog = null;
		cancelBiometric();
		super.onPause();
	}

	@Override protected void onStop() {
		cancelPresentation();
		if (approvalDialog != null) approvalDialog.dismiss(); approvalDialog = null;
		cancelBiometric();
		input.setText("");
		PinCredential.clear(firstPin); firstPin = null;
		if (step == Step.CONFIRM) step = Step.NEW;
		super.onStop();
	}

	@Override protected void onDestroy() {
		cancelPresentation();
		cancelBiometric(); pendingPrimary = null; pendingMode = null;
		PinCredential.clear(firstPin); firstPin = null;
		worker.shutdownNow(); super.onDestroy();
	}
}
