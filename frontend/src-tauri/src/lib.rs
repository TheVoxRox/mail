mod logs;
mod new_mail;
mod redact;
mod tray;
mod update_preference;
mod webview_defaults;

use std::path::PathBuf;
use std::sync::Mutex;

use tauri::{Emitter, LogicalSize, WebviewUrl, WebviewWindowBuilder};
use tauri_plugin_log::{RotationStrategy, Target, TargetKind};
use tauri_plugin_updater::UpdaterExt;

#[cfg_attr(mobile, tauri::mobile_entry_point)]
pub fn run() {
    let data_root = resolve_data_root();
    let log_dir = data_root.join("logs");
    let webview_dir = data_root.join("webview");

    tauri::Builder::default()
        /*
         * Must be registered first, and is not optional now that closing the
         * window only hides it: an app sitting in the tray still owns the data
         * directory and the backend port, so a second launch would otherwise
         * spawn a sidecar that exits 78 ("already running") and greet the user
         * with a boot error while their running app was one click away.
         */
        .plugin(tauri_plugin_single_instance::init(|app, _argv, _cwd| {
            log::info!("Second instance launched — surfacing the running window");
            tray::show_main_window(app);
        }))
        .plugin(configure_log_plugin(log_dir.clone()))
        .plugin(tauri_plugin_fs::init())
        .plugin(tauri_plugin_http::init())
        .plugin(tauri_plugin_shell::init())
        // Without its script: the page opens its links itself
        // (src/lib/externalLinks.ts), and the shell plugin's own script would
        // cancel the click first.
        .plugin(
            tauri_plugin_opener::Builder::new()
                .open_js_links_on_click(false)
                .build(),
        )
        .plugin(tauri_plugin_updater::Builder::new().build())
        .plugin(tauri_plugin_notification::init())
        .manage(PendingUpdate(Mutex::new(None)))
        .manage(DownloadedUpdate(Mutex::new(None)))
        .manage(tray::CloseBehavior::default())
        .manage(logs::LogsDir(log_dir.clone()))
        .invoke_handler(tauri::generate_handler![
            check_for_update,
            download_pending_update,
            install_pending_update,
            update_preference::get_update_startup_check,
            update_preference::set_update_startup_check,
            tray::configure_tray,
            tray::set_tray_tooltip,
            tray::set_close_behavior,
            new_mail::notify_new_mail,
            logs::export_logs,
            logs::log_sidecar_stderr,
            logs::log_sidecar_exit
        ])
        .on_window_event(tray::handle_window_event)
        .setup(move |app| {
            log::info!("Mail Tauri application started");
            log::info!("Data root: {}", data_root.display());
            log::info!("Log directory: {}", log_dir.display());
            log::info!("WebView2 user data directory: {}", webview_dir.display());

            let work_area = app.primary_monitor().ok().flatten().map(|monitor| {
                monitor
                    .work_area()
                    .size
                    .to_logical::<f64>(monitor.scale_factor())
            });
            let (restore_size, min_size) = window_sizes_for(work_area);
            log::info!(
                "Window sizing (logical px): restore {}x{}, min {}x{}",
                restore_size.width,
                restore_size.height,
                min_size.width,
                min_size.height
            );

            // Created with the product name alone, the one title that is the same
            // in every interface language. The shell cannot know which language
            // the webview will pick (a stored choice, else the Windows display
            // language), and a "loading" title written here was Czech for every
            // user, English ones included. The root layout ($lib/windowTitle)
            // sets the translated loading title as soon as the webview runs, and
            // the route's title once boot settles.
            let main_window = WebviewWindowBuilder::new(app, "main", WebviewUrl::default())
                .title("VoxRox Mail")
                .inner_size(restore_size.width, restore_size.height)
                .min_inner_size(min_size.width, min_size.height)
                .resizable(true)
                .maximized(true)
                .data_directory(webview_dir.clone())
                .additional_browser_args(&webview_browser_args())
                // Tauri's own drag-and-drop handler replaces WebView2's drop
                // target and forwards dropped files only to Rust, so the page's
                // `drop` never fired and neither the attachment picker nor the
                // vCard import received a file. The frontend handles drops
                // itself, and $lib/fileDropGuard.ts keeps a stray one from
                // opening the file in place of the app.
                .disable_drag_drop_handler()
                // WebView2's own form suggestions ("autofill") offered the
                // addresses typed into the account form before, in a popup
                // the browser draws outside the page: a screen reader read
                // nothing of it on the New account page, and the page cannot
                // give it a name or a role. The app has no field such a list
                // helps with — compose has its own address suggestions — so
                // it goes, and the profile stops recording what is typed into
                // forms. Passwords are a separate WebView2 setting that is off
                // by default.
                .general_autofill_enabled(false)
                .build()?;
            #[cfg(windows)]
            webview_defaults::install(&main_window);
            #[cfg(not(windows))]
            let _ = main_window;

            /*
             * Logged, not propagated: `?` here would turn "the notification
             * area would not take an icon" into "the mail client does not
             * start". Without a tray, set_close_behavior refuses to enable
             * hiding, so the window simply keeps quitting on close — the
             * behaviour from before the tray existed.
             */
            if let Err(err) = tray::create(app.handle()) {
                log::error!("Tray icon unavailable, continuing without it: {err}");
            }
            new_mail::open_window_on_click(app.handle());

            Ok(())
        })
        .run(tauri::generate_context!())
        .expect("error while running tauri application");
}

/// Ceiling for the WebView2 HTTP cache, which has none by default: unbounded,
/// it measured 22.8 MB in the production profile and 73 MB in the dev one.
/// Everything the webview loads comes from `tauri://localhost` or the sidecar
/// on loopback, so a refill costs no network, and 16 MB is ten times the whole
/// built frontend.
///
/// Only the separately stored entries count against the value. The blockfile
/// backend preallocates `data_0`..`data_3` (5.5 MB) whatever it is set to, so a
/// cap below that floor saves nothing. Measured over one 3-minute cold start on
/// the same workload: 9.9 MB of entry files uncapped, 2.8 MB at a 2 MB cap.
const WEBVIEW_DISK_CACHE_BYTES: u32 = 16 * 1024 * 1024;
// 0 is not "no cache" to Chromium — it means "pick the default", which is the
// unbounded behaviour the switch exists to replace. A const assertion rather
// than one inside a test: the value is a constant, so the wrong value should
// fail the build where it is edited, not a test somebody has to run.
const _: () = assert!(WEBVIEW_DISK_CACHE_BYTES > 0);

/// Chromium command line for the embedded WebView2.
///
/// Setting this **replaces** wry's default argument string rather than adding
/// to it (wry 0.55 `webview2/mod.rs` only builds its default when
/// `additional_browser_args` is `None`), so the features that default disables
/// — the PDF/mini-menu overlays and SmartScreen — are repeated here. Keep them
/// in one `--disable-features` switch: a second one does not merge, it wins.
///
/// `NetworkErrorLogging` joins them there. With it on, the host of an opt-in
/// remote image can answer with a policy that has the webview report every later
/// request to that host, whichever message it comes from, to an address the host
/// chose. That ties messages together across senders and accounts, as a cookie
/// would (content rendering audit F9). Nothing here reads such reports.
///
/// `--disable-component-update` turns off the component updater, which on a
/// default profile fetches and then keeps refreshing an ad-blocking ruleset
/// (Subresource Filter), on-device speech models, hyphenation data, Widevine
/// and several trust lists — 24 MB beside the app's own data in a profile that
/// had been running for weeks. Nothing here uses them: the webview renders the
/// local frontend plus mail bodies sanitized into a sandboxed `srcdoc`, and it
/// never navigates to a third-party page, because body links are handed to the
/// OS browser (`src/lib/mail/mailFrame.ts`).
///
/// What it costs: the only remote request the webview can still make is an
/// opt-in remote image, and for those the profile's copy of the revocation list
/// stops being refreshed — leaving the one compiled into the installed WebView2
/// runtime, which Edge updates on its own schedule.
///
/// `--force-renderer-accessibility` has Chromium build the page's
/// accessibility tree from the start. Without it, the webview first fires an
/// alert event to find out whether an assistive technology is listening, and
/// builds the tree only once one answers. A screen reader that looks at the
/// window in that gap can get the start screen's document before the tree
/// exists. NVDA then reads the document's address ("VoxRox Mail, dokument,
/// http://tauri.localhost/"). When the start lands focus on the folder heading,
/// it meets the document again as a new one and announces the landing twice:
/// once on the focus, and again when it has finished reading the document
/// (#1167). Heard on starts from the installer's finish page, whose timing
/// falls into the gap.
///
/// What it costs: the tree is kept current for every user, not only while a
/// screen reader is running.
fn webview_browser_args() -> String {
    format!(
        "--disable-features=msWebOOUI,msPdfOOUI,msSmartScreenProtection,NetworkErrorLogging \
         --disable-component-update \
         --disk-cache-size={WEBVIEW_DISK_CACHE_BYTES} \
         --force-renderer-accessibility"
    )
}

/// Restored (un-maximized) and minimum inner window size in logical px,
/// clamped to the monitor's work area. The 1280×800 / 1024×768 defaults
/// mirror the layout baselines in `viewport.functional.e2e.ts`, but they are
/// logical pixels: at 150–200 % display scaling (typical low-vision setups)
/// the 1024×768 minimum exceeds the whole screen, so an un-maximized window
/// would overflow past the taskbar with no way to shrink it. `None` (no
/// primary monitor detected) keeps the defaults.
fn window_sizes_for(work_area: Option<LogicalSize<f64>>) -> (LogicalSize<f64>, LogicalSize<f64>) {
    const RESTORE: LogicalSize<f64> = LogicalSize {
        width: 1280.0,
        height: 800.0,
    };
    const MIN: LogicalSize<f64> = LogicalSize {
        width: 1024.0,
        height: 768.0,
    };

    let Some(area) = work_area else {
        return (RESTORE, MIN);
    };

    // The work area bounds the *outer* frame; keep room for the title bar and
    // resize borders (Win11 ≈ 40 logical px vertically, 16 horizontally). The
    // floor guards against nonsensical monitor info.
    let max_inner_width = (area.width - 16.0).max(320.0);
    let max_inner_height = (area.height - 40.0).max(240.0);

    let clamp = |size: LogicalSize<f64>| LogicalSize {
        width: size.width.min(max_inner_width),
        height: size.height.min(max_inner_height),
    };
    (clamp(RESTORE), clamp(MIN))
}

/// The `Update` found by the last `check_for_update`, held so that
/// `install_pending_update` installs exactly what the prompt showed. Cloned
/// out (not taken) on install so a failed download can be retried; replaced
/// (or cleared) by every subsequent check, including after a channel switch.
struct PendingUpdate(Mutex<Option<tauri_plugin_updater::Update>>);

/// The verified installer bytes produced by `download_pending_update`.
///
/// Downloading and installing are two commands rather than one because the
/// webview has work to do between them: the installer overwrites the sidecar
/// launcher and its bundled JRE inside the install directory, and Windows will
/// not overwrite a file a live process holds open. The seam is what lets the
/// backend be shut down after the bytes are on disk but before the installer
/// is handed control.
///
/// The bytes stay Rust-side. `Update::download` verifies the signature before
/// it returns and `Update::install` does not re-check, so routing the package
/// through the renderer would put the one unverified copy of the installer on
/// the install path — the pinned pubkey would still have been checked, but no
/// longer on the bytes that actually run.
///
/// Cleared by every `check_for_update`, so a package can never outlive the
/// prompt that offered it.
struct DownloadedUpdate(Mutex<Option<DownloadedPackage>>);

struct DownloadedPackage {
    version: String,
    bytes: Vec<u8>,
}

/// Download progress, pushed to the webview so the update dialog can show a
/// bar instead of a static "installing" label for the length of a download
/// that carries a whole JRE.
const UPDATE_PROGRESS_EVENT: &str = "update://download-progress";

/// Emit interval when the server sends no `Content-Length`. Without a total
/// there is no percentage to step on, and the dialog only needs enough events
/// to show that something is still moving.
const PROGRESS_EMIT_BYTES: u64 = 4 * 1024 * 1024;

#[derive(Clone, serde::Serialize)]
#[serde(rename_all = "camelCase")]
struct DownloadProgress {
    downloaded: u64,
    /// `None` when the server sent no `Content-Length` — the dialog then shows
    /// an indeterminate bar rather than inventing a denominator.
    total: Option<u64>,
}

#[derive(serde::Serialize)]
#[serde(rename_all = "camelCase")]
struct UpdateMetadata {
    version: String,
    current_version: String,
    date: Option<String>,
    body: Option<String>,
}

/// latest.json of the beta update channel (a moving GitHub release refreshed
/// by .github/workflows/beta-channel.yml). Compile-time overridable so CI can
/// move the URL without a source change; an empty value (an unset Actions var
/// still materializes as an empty env var) falls back to the default.
fn beta_updater_endpoint() -> &'static str {
    match option_env!("TAURI_UPDATER_BETA_ENDPOINT") {
        Some(url) if !url.is_empty() => url,
        _ => "https://github.com/TheVoxRox/mail/releases/download/beta/latest.json",
    }
}

/// Maps an update-channel name from the webview onto an optional endpoint
/// override. `stable` maps to `None` on purpose: the stable channel keeps the
/// endpoints baked into the updater plugin config, so the release config
/// remains their single source of truth. Only known channel names are
/// accepted — the webview can never supply a URL, keeping the endpoint set
/// pinned even if the renderer is compromised (signature pinning stays the
/// trust anchor either way).
fn beta_endpoint_override(channel: &str) -> Result<Option<&'static str>, String> {
    match channel {
        "stable" => Ok(None),
        "beta" => Ok(Some(beta_updater_endpoint())),
        other => Err(format!("unknown update channel: {other}")),
    }
}

#[tauri::command]
async fn check_for_update(
    app: tauri::AppHandle,
    pending: tauri::State<'_, PendingUpdate>,
    downloaded: tauri::State<'_, DownloadedUpdate>,
    channel: String,
) -> Result<Option<UpdateMetadata>, String> {
    let mut builder = app.updater_builder();
    if let Some(endpoint) = beta_endpoint_override(&channel)? {
        let url = tauri::Url::parse(endpoint).map_err(|err| err.to_string())?;
        builder = builder
            .endpoints(vec![url])
            .map_err(|err| err.to_string())?;
    }

    let update = builder
        .build()
        .map_err(|err| err.to_string())?
        .check()
        .await
        .map_err(|err| err.to_string())?;

    let metadata = update.as_ref().map(|update| UpdateMetadata {
        version: update.version.clone(),
        current_version: update.current_version.clone(),
        date: update.date.map(|date| date.to_string()),
        body: update.body.clone(),
    });

    *pending.0.lock().unwrap_or_else(|err| err.into_inner()) = update;
    // A package downloaded for a previous answer must not survive a new one:
    // the version pin below would still catch it, but leaving it there means
    // holding an installer nothing can install.
    *downloaded.0.lock().unwrap_or_else(|err| err.into_inner()) = None;
    Ok(metadata)
}

/// Reads the pending update, failing unless it is the version the prompt named.
///
/// The webview names the version its prompt showed. The pending slot is
/// replaced by every check (cleared on a no-update result), so without this pin
/// a stale prompt could act on a different build than the one the user
/// approved — failing is better.
fn take_expected_update(
    pending: &tauri::State<'_, PendingUpdate>,
    expected_version: &str,
) -> Result<tauri_plugin_updater::Update, String> {
    let update = pending
        .0
        .lock()
        .unwrap_or_else(|err| err.into_inner())
        .clone()
        .ok_or_else(|| "no update is pending installation".to_string())?;

    if update.version != expected_version {
        return Err(format!(
            "pending update is {}, but the prompt offered {}",
            update.version, expected_version
        ));
    }

    Ok(update)
}

#[tauri::command]
async fn download_pending_update(
    app: tauri::AppHandle,
    pending: tauri::State<'_, PendingUpdate>,
    downloaded: tauri::State<'_, DownloadedUpdate>,
    expected_version: String,
) -> Result<(), String> {
    let update = take_expected_update(&pending, &expected_version)?;

    let mut received: u64 = 0;
    let mut last_percent: Option<u64> = None;
    let mut last_bytes: u64 = 0;

    // Signature verification happens in here, against the pinned pubkey,
    // before the bytes are handed back.
    let bytes = update
        .download(
            |chunk, total| {
                received += chunk as u64;
                // The chunk callback fires thousands of times for an installer
                // this size, and one IPC event per chunk would flood a channel
                // the dialog cannot render that fast. A bar only moves in whole
                // percents, so that is the step.
                let emit = match total {
                    Some(total) if total > 0 => {
                        let percent = received.saturating_mul(100) / total;
                        last_percent != Some(percent) && {
                            last_percent = Some(percent);
                            true
                        }
                    }
                    _ => received.saturating_sub(last_bytes) >= PROGRESS_EMIT_BYTES,
                };
                if emit {
                    last_bytes = received;
                    // Progress is advisory: a failed emit must not fail the
                    // download the user is waiting for.
                    let _ = app.emit(
                        UPDATE_PROGRESS_EVENT,
                        DownloadProgress {
                            downloaded: received,
                            total,
                        },
                    );
                }
            },
            || {},
        )
        .await
        .map_err(|err| err.to_string())?;

    *downloaded.0.lock().unwrap_or_else(|err| err.into_inner()) = Some(DownloadedPackage {
        version: update.version,
        bytes,
    });
    Ok(())
}

#[tauri::command]
async fn install_pending_update(
    pending: tauri::State<'_, PendingUpdate>,
    downloaded: tauri::State<'_, DownloadedUpdate>,
    expected_version: String,
) -> Result<(), String> {
    let update = take_expected_update(&pending, &expected_version)?;

    // Taken, not borrowed. `bytes` is a whole NSIS installer with a JRE inside
    // it, so it is on the order of a hundred megabytes. The success path never
    // frees anything (install() ends the process), but the error path returns
    // into an app that goes on running, and borrowing left those megabytes in
    // managed state for the rest of the session — reachable only by a later
    // check_for_update happening to clear the slot. Taking drops them here.
    let mut guard = downloaded.0.lock().unwrap_or_else(|err| err.into_inner());
    let package = guard
        .take()
        .ok_or_else(|| "no update has been downloaded".to_string())?;
    // Nothing below needs the slot, and install() does not return on Windows.
    drop(guard);

    // Same pin again on the package itself: the download and the install are
    // separate calls, so a check between them could have moved the pending
    // slot on while these bytes stayed behind. Such a package is dropped rather
    // than put back, for the reason check_for_update clears the slot at all: an
    // installer no version pin can accept is an installer nothing can install.
    if package.version != expected_version {
        return Err(format!(
            "downloaded update is {}, but the prompt offered {}",
            package.version, expected_version
        ));
    }

    // On Windows this spawns the installer and ends the process with
    // std::process::exit(0), so nothing after it runs — including the
    // webview's beforeunload hooks. Whatever has to happen before the
    // installer touches the install directory has to have happened already.
    update
        .install(&package.bytes)
        .map_err(|err| err.to_string())
}

/// Resolves the unified `<vendor>/Mail[suffix]` data root under the OS-specific
/// local data directory. The `MAIL_DATA_SUFFIX` env var (typically `.dev` set by
/// `scripts/tauri-dev-with-env.mjs`) selects the dev sibling so that dev runs
/// stay isolated from a production install without forking the bundle identifier.
fn resolve_data_root() -> PathBuf {
    let suffix = std::env::var("MAIL_DATA_SUFFIX").unwrap_or_default();
    let base =
        dirs::data_local_dir().expect("local data directory is unavailable on this platform");
    data_root_under(base, &suffix)
}

/// Builds the `<base>/VoxRox/Mail[suffix]` data root. Split out from
/// `resolve_data_root` so the vendor/suffix layout can be unit-tested without
/// touching the process environment or the OS local-data directory.
fn data_root_under(base: PathBuf, suffix: &str) -> PathBuf {
    base.join("VoxRox").join(format!("Mail{suffix}"))
}

fn configure_log_plugin<R: tauri::Runtime>(log_dir: PathBuf) -> tauri::plugin::TauriPlugin<R> {
    let file_log = Target::new(TargetKind::Folder {
        path: log_dir,
        file_name: Some("mail-frontend".into()),
    });

    let targets = if cfg!(debug_assertions) {
        vec![Target::new(TargetKind::Stdout)]
    } else {
        vec![file_log]
    };

    // The plugin's default keeps one 40 kB file and deletes it when full, which
    // the sidecar's stderr and exits (logs.rs) would run through in one bad
    // start. Two older files are kept next to the live one.
    tauri_plugin_log::Builder::default()
        .level(log::LevelFilter::Info)
        .targets(targets)
        .max_file_size(1_000_000)
        .rotation_strategy(RotationStrategy::KeepSome(2))
        .build()
}

#[cfg(test)]
mod tests {
    use super::{
        beta_endpoint_override, data_root_under, webview_browser_args, window_sizes_for,
        UpdateMetadata, WEBVIEW_DISK_CACHE_BYTES,
    };
    use std::path::{Path, PathBuf};
    use tauri::LogicalSize;

    #[test]
    fn stable_channel_keeps_the_baked_endpoints() {
        assert_eq!(beta_endpoint_override("stable"), Ok(None));
    }

    #[test]
    fn beta_channel_overrides_with_a_valid_https_endpoint() {
        let endpoint = beta_endpoint_override("beta")
            .expect("beta must be a known channel")
            .expect("beta must override the endpoint");
        let url = tauri::Url::parse(endpoint).expect("beta endpoint must be a valid URL");
        assert_eq!(url.scheme(), "https");
        assert!(endpoint.ends_with("/latest.json"));
    }

    #[test]
    fn unknown_channels_are_rejected() {
        let err = beta_endpoint_override("nightly").expect_err("unknown channel must fail");
        assert!(err.contains("nightly"));
    }

    #[test]
    fn update_metadata_serializes_camel_case_for_the_webview() {
        let metadata = UpdateMetadata {
            version: "0.2.0-beta.1".into(),
            current_version: "0.1.0".into(),
            date: None,
            body: None,
        };
        let value = serde_json::to_value(metadata).expect("metadata must serialize");
        assert_eq!(value["version"], "0.2.0-beta.1");
        assert_eq!(value["currentVersion"], "0.1.0");
        assert!(value["date"].is_null());
    }

    #[test]
    fn window_sizes_keep_defaults_on_a_large_work_area() {
        let (restore, min) = window_sizes_for(Some(LogicalSize {
            width: 1904.0,
            height: 1040.0,
        }));
        assert_eq!(
            restore,
            LogicalSize {
                width: 1280.0,
                height: 800.0
            }
        );
        assert_eq!(
            min,
            LogicalSize {
                width: 1024.0,
                height: 768.0
            }
        );
    }

    #[test]
    fn window_sizes_keep_defaults_without_a_monitor() {
        assert_eq!(
            window_sizes_for(None),
            window_sizes_for(Some(LogicalSize {
                width: 4000.0,
                height: 4000.0,
            }))
        );
    }

    #[test]
    fn window_sizes_clamp_restore_height_on_a_125_percent_1080p_display() {
        // 1920×1080 at 125 % scaling: logical work area ≈ 1536×824 with the
        // taskbar deducted. Only the restored height overflows (by ~16 px).
        let (restore, min) = window_sizes_for(Some(LogicalSize {
            width: 1536.0,
            height: 824.0,
        }));
        assert_eq!(
            restore,
            LogicalSize {
                width: 1280.0,
                height: 784.0
            }
        );
        assert_eq!(
            min,
            LogicalSize {
                width: 1024.0,
                height: 768.0
            }
        );
    }

    #[test]
    fn window_sizes_clamp_everything_on_a_200_percent_1080p_display() {
        // 1920×1080 at 200 % scaling: logical work area ≈ 960×516 — smaller
        // than the 1024×768 minimum in both axes.
        let (restore, min) = window_sizes_for(Some(LogicalSize {
            width: 960.0,
            height: 516.0,
        }));
        assert_eq!(
            restore,
            LogicalSize {
                width: 944.0,
                height: 476.0
            }
        );
        assert_eq!(min, restore);
    }

    #[test]
    fn webview_args_repeat_the_defaults_they_replace() {
        let args = webview_browser_args();

        // wry passes these three when the app sets no arguments of its own, and
        // stops passing them the moment it does. Dropping them here would put
        // the PDF/mini-menu overlays and SmartScreen back.
        for feature in ["msWebOOUI", "msPdfOOUI", "msSmartScreenProtection"] {
            assert!(args.contains(feature), "{args} must keep {feature}");
        }
        assert_eq!(
            args.matches("--disable-features=").count(),
            1,
            "a second --disable-features switch overrides the first instead of merging: {args}"
        );
    }

    #[test]
    fn webview_args_turn_off_network_error_reports() {
        let args = webview_browser_args();

        // In the one switch, not only somewhere in the line: with the reports on,
        // an image host ties messages together (content rendering audit F9).
        let disabled = args
            .split(' ')
            .find_map(|arg| arg.strip_prefix("--disable-features="))
            .expect("the arguments must disable features");
        assert!(
            disabled
                .split(',')
                .any(|feature| feature == "NetworkErrorLogging"),
            "{args}"
        );
    }

    #[test]
    fn webview_args_turn_off_the_component_updater_and_cap_the_cache() {
        let args = webview_browser_args();

        assert!(args.contains(" --disable-component-update"), "{args}");
        assert!(
            args.contains(&format!(" --disk-cache-size={WEBVIEW_DISK_CACHE_BYTES}")),
            "{args}"
        );
    }

    #[test]
    fn webview_args_build_the_accessibility_tree_before_anyone_asks() {
        let args = webview_browser_args();

        // Without it the screen reader's first look at the start screen can
        // come before the tree exists, and NVDA then announces the start's
        // landing on the folder heading twice (#1167).
        assert!(
            args.split(' ')
                .any(|arg| arg == "--force-renderer-accessibility"),
            "{args}"
        );
    }

    #[test]
    fn data_root_without_suffix_is_the_production_folder() {
        let root = data_root_under(PathBuf::from("/base"), "");
        assert_eq!(root, Path::new("/base").join("VoxRox").join("Mail"));
    }

    #[test]
    fn dev_suffix_yields_an_isolated_sibling_of_production() {
        let base = PathBuf::from("/base");
        let prod = data_root_under(base.clone(), "");
        let dev = data_root_under(base, ".dev");

        assert_eq!(dev, Path::new("/base").join("VoxRox").join("Mail.dev"));
        // Same parent (one vendor folder) but never the same directory, so a dev
        // run can never read or clobber the production install's data.
        assert_eq!(dev.parent(), prod.parent());
        assert_ne!(dev, prod);
    }
}
