; This is the Tauri bundler's installer.nsi (tauri-cli 2.13.1) with the changes
; this app needs, so a bundler fix reaches it only when it is ported here. The
; bundler's own includes (pages\reinstall.nsh, webview2.nsh, process.nsh and the
; rest) are written next to it at build time and are used as they are.
;
; A variable read without being declared, or declared and never used, fails
; the build: NSIS would print its name where its value belongs, which is how a
; language string can ship broken (the bundler's own tests compile its template
; the same way).
!pragma warning error 6000
!pragma warning error 6001

Target {{installer_target}}
Unicode {{unicode}}
ManifestDPIAware true
; Add in `dpiAwareness` `PerMonitorV2` to manifest for Windows 10 1607+ (note this should not affect lower versions since they should be able to ignore this and pick up `dpiAware` `true` set by `ManifestDPIAware true`)
; Currently undocumented on NSIS's website but is in the Docs folder of source tree, see
; https://github.com/kichik/nsis/blob/5fc0b87b819a9eec006df4967d08e522ddd651c9/Docs/src/attributes.but#L286-L300
; https://github.com/tauri-apps/tauri/pull/10106
ManifestDPIAwareness PerMonitorV2

!if "{{compression}}" == "none"
  SetCompress off
!else
  ; Set the compression algorithm. We default to LZMA.
  SetCompressor /SOLID "{{compression}}"
!endif

; Keep above !include to stay ahead of any plugin command
; see https://github.com/tauri-apps/tauri/pull/15422#discussion_r3289239624
{{#if signed_plugins_path}}
!addplugindir "{{signed_plugins_path}}"
{{else}}
{{#each additional_plugins_paths}}
!addplugindir "{{this}}"
{{/each}}
{{/if}}

!include MUI2.nsh
!include FileFunc.nsh
!include x64.nsh
!include WordFunc.nsh
!include "FileAssociation.nsh"
!include "Win\COM.nsh"
!include "Win\Propkey.nsh"
!include "Win\RestartManager.nsh"
!include "StrFunc.nsh"
${StrCase}
${StrLoc}

; The tauri directory, i.e. the one holding `tauri.conf.json`. Defined here
; rather than with the other defines below because the installer hooks are
; included on the next line and a hook can only use what is already defined,
; and pointing at a file kept next to the config is what a hook needs it for:
;   !define MUI_UNICON "${TAURIDIR}\nsis\uninstall.ico"
{{#if tauri_dir}}
!define TAURIDIR "{{tauri_dir}}"
{{/if}}

{{#if installer_hooks}}
!include "{{installer_hooks}}"
{{/if}}

!define MANUFACTURER "{{manufacturer}}"
!define PRODUCTNAME "{{product_name}}"
!define VERSION "{{version}}"
!define VERSIONWITHBUILD "{{version_with_build}}"
!define HOMEPAGE "{{homepage}}"
!define INSTALLMODE "{{install_mode}}"
!define LICENSE "{{license}}"
!define INSTALLERICON "{{installer_icon}}"
!define SIDEBARIMAGE "{{sidebar_image}}"
!define HEADERIMAGE "{{header_image}}"
!define UNINSTALLERICON "{{uninstaller_icon}}"
!define UNINSTALLERHEADERIMAGE "{{uninstaller_header_image}}"
!define MAINBINARYNAME "{{main_binary_name}}"
!define MAINBINARYSRCPATH "{{main_binary_path}}"
!define BUNDLEID "{{bundle_id}}"
!define COPYRIGHT "{{copyright}}"
!define OUTFILE "{{out_file}}"
!define ARCH "{{arch}}"
!define ALLOWDOWNGRADES "{{allow_downgrades}}"
!define DISPLAYLANGUAGESELECTOR "{{display_language_selector}}"
!define INSTALLWEBVIEW2MODE "{{install_webview2_mode}}"
!define WEBVIEW2INSTALLERARGS "{{webview2_installer_args}}"
!define WEBVIEW2BOOTSTRAPPERPATH "{{webview2_bootstrapper_path}}"
!define WEBVIEW2INSTALLERPATH "{{webview2_installer_path}}"
!define MINIMUMWEBVIEW2VERSION "{{minimum_webview2_version}}"
!define WINDOWSUNINSTKEY "Software\Microsoft\Windows\CurrentVersion\Uninstall"
!define UNINSTKEY "${WINDOWSUNINSTKEY}\${PRODUCTNAME}"
!define MANUKEY "Software\${MANUFACTURER}"
!define MANUPRODUCTKEY "${MANUKEY}\${PRODUCTNAME}"
!define UNINSTALLERSIGNCOMMAND "{{uninstaller_sign_cmd}}"
!define ESTIMATEDSIZE "{{estimated_size}}"
!define STARTMENUFOLDER "{{start_menu_folder}}"
; Per-user install lives under Programs\ so the binaries do NOT share a folder
; with the app's runtime data (the sidecar keeps mail.db + logs in
; %LOCALAPPDATA%\VoxRox\Mail). Keeping code and data separate mirrors the old
; perMachine layout (Program Files vs LocalAppData) after the move to
; installMode: currentUser.
!define INSTALLDIRSUBPATH "Programs\VoxRox\Mail"
; Where the privacy page records "check for updates when the application
; starts". The application reads and writes the same value
; (frontend/src-tauri/src/update_preference.rs, whose test holds it to these two
; lines), so it is fixed here rather than derived from MANUFACTURER and
; PRODUCTNAME: renaming the publisher must not orphan the answer.
!define UPDATECHECKKEY "Software\VoxRox\Mail"
!define UPDATECHECKVALUE "UpdateStartupCheck"
; The sidecar launcher, as the `binaries` loop below installs it from
; `externalBin` in tauri.conf.json (scripts/nsis-installer-template.test.mjs
; holds the two together). The launcher and the JVM process under it both run
; from this image, which is what RELEASE_CHECKLIST §6 counts as two processes.
!define SIDECARBINARYNAME "voxrox-mail-backend"

; Upstream also adds `${ADDITIONALPLUGINSPATH}` here, a define the bundler no
; longer sets; the plugin directories come in through the block above.

; Command line arguments without the executable path
Var InstallerArgs

; Command line flags, set to 1 when the flag was passed to the installer
Var PassiveMode    ; /P
Var UpdateMode     ; /UPDATE
Var NoShortcutMode ; /NS

; Start menu folder picked in the start menu page,
; also used by the uninstaller to find the shortcut to delete
Var AppStartMenuFolder

; Uninstall registry key of a previous WiX installation,
; empty when we are not migrating away from WiX
Var WixUninstallKey

; Install directory of a previous installation, read from the registry
Var PreviousInstallDir

; Main binary name of a previous installation, read from the registry.
; We used to use the product name as main binary name,
; so this is not necessarily `${MAINBINARYNAME}.exe`
Var OldMainBinaryName

; Install directory passed with `/D=`, empty if there is none.
; Kept because `MULTIUSER_INIT` overwrites $INSTDIR when install mode is `both`
Var CmdLineInstallDir

; Version of a previous installation, empty if there is none
Var ExistingVersion

; How ${VERSION} compares to the version of a previous installation,
; 0 if equal, 1 if we are upgrading and -1 if we are downgrading
Var VersionCompareResult

; Macros and variables only, with no instructions and no dependency on installer
; state, so that they stay safe to include from anywhere in a template
!include "console.nsh"
!include "context.nsh"
!include "dpi.nsh"
!include "process.nsh"
!include "shell.nsh"

; Functions built on top of the macros above
!include "shortcuts.nsh"

; CheckIfAppIsRunning on the shell finds only processes running voxrox-mail.exe.
; The sidecar outlives a shell killed under it: its parent-death watchdog
; (ParentProcessWatchdog.java) shuts Spring down gracefully, for up to ten
; seconds, and holds app\ and runtime\ open meanwhile, while the installer
; would already be writing them and the uninstaller deleting them. So the
; same check runs on the sidecar's image, without a question of its own:
; whoever got this far has agreed to the shell being closed, or no shell was
; running and the sidecar is an orphan. Passive mode is what skips the
; question inside the stock macro, so it is set for this one call. The macro
; aborts the install when it cannot end the processes.
Var ShellCheckPassiveMode
!macro CheckIfSidecarIsRunning
  StrCpy $ShellCheckPassiveMode $PassiveMode
  StrCpy $PassiveMode 1
  !insertmacro CheckIfAppIsRunning "$INSTDIR\${SIDECARBINARYNAME}.exe" "${PRODUCTNAME}"
  StrCpy $PassiveMode $ShellCheckPassiveMode
!macroend

Name "${PRODUCTNAME}"
BrandingText "${COPYRIGHT}"
OutFile "${OUTFILE}"

; We don't actually use this value as default install path,
; it's just for nsis to append the product name folder in the directory selector
; https://nsis.sourceforge.io/Reference/InstallDir
!define PLACEHOLDER_INSTALL_DIR "placeholder\${INSTALLDIRSUBPATH}"
InstallDir "${PLACEHOLDER_INSTALL_DIR}"

VIProductVersion "${VERSIONWITHBUILD}"
VIAddVersionKey "ProductName" "${PRODUCTNAME}"
VIAddVersionKey "FileDescription" "${PRODUCTNAME}"
VIAddVersionKey "LegalCopyright" "${COPYRIGHT}"
VIAddVersionKey "FileVersion" "${VERSION}"
VIAddVersionKey "ProductVersion" "${VERSION}"

; Uninstaller signing command
!if "${UNINSTALLERSIGNCOMMAND}" != ""
  !uninstfinalize '${UNINSTALLERSIGNCOMMAND}'
!endif

; Handle install mode, `perUser`, `perMachine` or `both`
!if "${INSTALLMODE}" == "perMachine"
  RequestExecutionLevel admin
!endif

!if "${INSTALLMODE}" == "currentUser"
  RequestExecutionLevel user
!endif

!if "${INSTALLMODE}" == "both"
  !define MULTIUSER_MUI
  !define MULTIUSER_INSTALLMODE_INSTDIR "${INSTALLDIRSUBPATH}"
  !define MULTIUSER_INSTALLMODE_COMMANDLINE
  !if "${ARCH}" == "x64"
    !define MULTIUSER_USE_PROGRAMFILES64
  !else if "${ARCH}" == "arm64"
    !define MULTIUSER_USE_PROGRAMFILES64
  !endif
  !define MULTIUSER_INSTALLMODE_DEFAULT_REGISTRY_KEY "${UNINSTKEY}"
  !define MULTIUSER_INSTALLMODE_DEFAULT_REGISTRY_VALUENAME "CurrentUser"
  !define MULTIUSER_INSTALLMODEPAGE_SHOWUSERNAME
  !define MULTIUSER_INSTALLMODE_FUNCTION SetMultiUserInstallLocation
  !define MULTIUSER_EXECUTIONLEVEL Highest
  !include MultiUser.nsh
!endif

; Installer icon, unless an installer hook already defined one
!if "${INSTALLERICON}" != ""
  !ifndef MUI_ICON
    !define MUI_ICON "${INSTALLERICON}"
  !endif
!endif

; Installer sidebar image
!if "${SIDEBARIMAGE}" != ""
  !define MUI_WELCOMEFINISHPAGE_BITMAP "${SIDEBARIMAGE}"
!endif

; Enable header images for installer and uninstaller pages when either image is configured.
!if "${HEADERIMAGE}" != ""
  !define MUI_HEADERIMAGE
!else if "${UNINSTALLERHEADERIMAGE}" != ""
  !define MUI_HEADERIMAGE
!endif

; Installer header image
!if "${HEADERIMAGE}" != ""
  !define MUI_HEADERIMAGE_BITMAP "${HEADERIMAGE}"
!endif

; Uninstaller header image
!if "${UNINSTALLERHEADERIMAGE}" != ""
  !define MUI_HEADERIMAGE_UNBITMAP "${UNINSTALLERHEADERIMAGE}"
!endif

; Uninstaller icon, unless an installer hook already defined one
!if "${UNINSTALLERICON}" != ""
  !ifndef MUI_UNICON
    !define MUI_UNICON "${UNINSTALLERICON}"
  !endif
!endif

; Define registry key to store installer language
!define MUI_LANGDLL_REGISTRY_ROOT "HKCU"
!define MUI_LANGDLL_REGISTRY_KEY "${MANUPRODUCTKEY}"
!define MUI_LANGDLL_REGISTRY_VALUENAME "Installer Language"

; Cancel, or Escape, asks before it ends the installer or the uninstaller,
; with No as the default answer. Without the question the window closed at
; once and nothing said so: with NVDA the next thing heard was the window
; behind it, and the maintainer took the installation for done (heard
; 2026-12-21, #1164). The question is MUI's own message box in MUI's own
; words for each language. Passive and silent runs offer no Cancel, and the
; script's own Quit does not ask.
!define MUI_ABORTWARNING
!define MUI_ABORTWARNING_CANCEL_DEFAULT
!define MUI_UNABORTWARNING
!define MUI_UNABORTWARNING_CANCEL_DEFAULT

; Installer pages, must be ordered as they appear
; 1. License Page (if defined)
!if "${LICENSE}" != ""
  !define MUI_PAGE_CUSTOMFUNCTION_PRE SkipIfPassive
  !insertmacro MUI_PAGE_LICENSE "${LICENSE}"
!endif

; 2. Install mode (if it is set to `both`)
!if "${INSTALLMODE}" == "both"
  !define MUI_PAGE_CUSTOMFUNCTION_PRE SkipIfPassive
  !insertmacro MULTIUSER_PAGE_INSTALLMODE
!endif

; Text a page shows to be read, put where NVDA does not read it unasked. NVDA
; announces a page as a "property page" whose description is every label on
; it, and speaks that description before the control that has focus. Heard
; with NVDA, the reinstall page read its message before the option focus starts
; on, the privacy page both of its paragraphs before the checkbox, and the
; finish page its title and two sentences before Run, so the one decision on
; each page came last. A read-only multi-line field is left out of that
; description, looks like the label it replaces, and is read on demand with
; Shift+Tab and the arrow keys, the way a license text is. Enter does nothing
; in it: a multi-line field hands Enter to its parent, the page, and not to
; the default button. Called like ${NSD_CreateLabel}: x y width height text,
; and pushes the field's handle.
!define CreateReadOnlyText "nsDialogs::CreateControl EDIT ${DEFAULT_STYLES}|${WS_TABSTOP}|${ES_MULTILINE}|${ES_READONLY}|${ES_AUTOVSCROLL} 0"

; The buttons of the installer's and the uninstaller's finish page (PageFinish,
; un.PageFinish): Next says Finish, and Back and Cancel are off, since there is
; nothing left to go back to or to cancel. Clobbers $0.
!macro FinishPageButtons
  GetDlgItem $0 $HWNDPARENT 1
  SendMessage $0 ${WM_SETTEXT} 0 "STR:$(finishPageButton)"
  GetDlgItem $0 $HWNDPARENT 3
  EnableWindow $0 0
  GetDlgItem $0 $HWNDPARENT 2
  EnableWindow $0 0
!macroend

; The reinstall page's two options, placed the way the options on the other
; pages are: flush with the text above them, right below it, as wide as the
; page and 12u high. The bundler indents them 30u, leaves 26u between them and
; the text, and makes them 8u high, which cuts an option that wraps in half.
; Called like ${NSD_CreateRadioButton} (x y width height text). Only the
; bundler's two rows are mapped; a row this does not know fails the build, so
; a bundler change to the page gets ported rather than drawn unchecked.
!macro ReinstallPageOption x y width height text
  !if "${y}" == "50u"
    nsDialogs::CreateControl ${__NSD_RadioButton_CLASS} ${__NSD_RadioButton_STYLE} ${__NSD_RadioButton_EXSTYLE} 0 30u 100% 12u "${text}"
  !else if "${y}" == "70u"
    nsDialogs::CreateControl ${__NSD_RadioButton_CLASS} ${__NSD_RadioButton_STYLE} ${__NSD_RadioButton_EXSTYLE} 0 45u 100% 12u "${text}"
  !else
    !error "pages\reinstall.nsh places an option at ${y}: map that row in ReinstallPageOption"
  !endif
!macroend

; 3. Custom page to ask user if he wants to reinstall/uninstall
;    only if a previous installation was detected
;
;    The page is the bundler's own pages\reinstall.nsh. For the length of the
;    include, ${NSD_CreateLabel} creates a read-only text field instead
;    (CreateReadOnlyText above), since the page's message is its one label,
;    and ${NSD_CreateRadioButton} places its options (ReinstallPageOption
;    above). The defines are expanded where the page's function is compiled,
;    so nothing after the include sees the change.
!define NSD_CreateLabel_OF_NSDIALOGS "${NSD_CreateLabel}"
!undef NSD_CreateLabel
!define NSD_CreateLabel "${CreateReadOnlyText}"
!define NSD_CreateRadioButton_OF_NSDIALOGS "${NSD_CreateRadioButton}"
!undef NSD_CreateRadioButton
!define NSD_CreateRadioButton "!insertmacro ReinstallPageOption"
!include "pages\reinstall.nsh"
!undef NSD_CreateLabel
!define NSD_CreateLabel "${NSD_CreateLabel_OF_NSDIALOGS}"
!undef NSD_CreateLabel_OF_NSDIALOGS
!undef NSD_CreateRadioButton
!define NSD_CreateRadioButton "${NSD_CreateRadioButton_OF_NSDIALOGS}"
!undef NSD_CreateRadioButton_OF_NSDIALOGS
Page custom PageReinstall PageLeaveReinstall

; 3a. Privacy page: what the application sends over the network, and whether it
;     may check for updates when it starts. SignPath Foundation's terms for free
;     code signing ask for this pair -- the policy shown during installation and
;     an option there to turn the transfer off -- and that check is the one
;     transfer the user does not start. Passive and update runs skip it, and a
;     silent run shows no pages: those installs ask nothing, so they record
;     nothing and an earlier answer stays in place.
Var PrivacyPageCheckbox
Var UpdateCheckChoice
Page custom PagePrivacy PageLeavePrivacy
Function PagePrivacy
  ${If} $PassiveMode = 1
  ${OrIf} $UpdateMode = 1
    Abort
  ${EndIf}

  ; Offer the answer given before: on this page earlier in the same run (Back),
  ; else the recorded one, else on -- which is also the application's default.
  ${If} $UpdateCheckChoice == ""
    StrCpy $UpdateCheckChoice 1
    ClearErrors
    ReadRegDWORD $0 HKCU "${UPDATECHECKKEY}" "${UPDATECHECKVALUE}"
    ${IfNot} ${Errors}
    ${AndIf} $0 = 0
      StrCpy $UpdateCheckChoice 0
    ${EndIf}
  ${EndIf}

  !insertmacro MUI_HEADER_TEXT "$(privacyPageTitle)" "$(privacyPageSubtitle)"
  nsDialogs::Create 1018
  Pop $0
  ${IfThen} $(^RTL) = 1 ${|} nsDialogs::SetRTL $(^RTL) ${|}

  ; The text is a read-only multi-line field, not a label (CreateReadOnlyText).
  ; It comes first in the tab order, so Shift+Tab from the checkbox reaches the
  ; link and then the text.
  ${CreateReadOnlyText} 0 0 100% 84u "$(privacyPageText)"
  Pop $0

  ${NSD_CreateLink} 0 90u 100% 12u "$(privacyPolicyLink)"
  Pop $0
  ${NSD_OnClick} $0 PrivacyPageOpenPolicy

  ${NSD_CreateCheckbox} 0 110u 100% 12u "$(updateStartupCheck)"
  Pop $PrivacyPageCheckbox
  ${If} $UpdateCheckChoice = 1
    ${NSD_Check} $PrivacyPageCheckbox
  ${EndIf}

  ; Back leads to the reinstall page, which shows only while an installation
  ; is there: never on a first install, and no longer once the installation it
  ; showed has just been uninstalled from it. With no page to go back to, NSIS
  ; closes the installer without a word, so Back is hidden then, the way NSIS
  ; hides it on a first page. $ReinstallDialog is set only once that page has
  ; shown, and the key is the one the page looks for.
  ReadRegStr $1 SHCTX "${UNINSTKEY}" ""
  ReadRegStr $2 SHCTX "${UNINSTKEY}" "UninstallString"
  ${If} $ReinstallDialog == ""
  ${OrIf} "$1$2" == ""
    GetDlgItem $1 $HWNDPARENT 3
    ShowWindow $1 ${SW_HIDE}
  ${EndIf}

  ; The checkbox is the decision the page exists for, so focus starts there.
  ${NSD_SetFocus} $PrivacyPageCheckbox
  nsDialogs::Show
FunctionEnd
Function PrivacyPageOpenPolicy
  Pop $0 ; the link's handle, pushed by nsDialogs
  ExecShell "open" "$(privacyPolicyUrl)"
FunctionEnd
Function PageLeavePrivacy
  ${NSD_GetState} $PrivacyPageCheckbox $0
  ${If} $0 = ${BST_CHECKED}
    StrCpy $UpdateCheckChoice 1
  ${Else}
    StrCpy $UpdateCheckChoice 0
  ${EndIf}
FunctionEnd

; The stock welcome page and directory page are left out on purpose: the
; install directory is fixed to INSTALLDIRSUBPATH.

; 4. Start menu shortcut page (always skipped — folder is fixed to STARTMENUFOLDER)
!if "${STARTMENUFOLDER}" != ""
  !define MUI_STARTMENUPAGE_DEFAULTFOLDER "${STARTMENUFOLDER}"
!endif
!define MUI_PAGE_CUSTOMFUNCTION_PRE Skip
!insertmacro MUI_PAGE_STARTMENU Application $AppStartMenuFolder

; 5. Installation page
!insertmacro MUI_PAGE_INSTFILES

; 6. Finish page
;
; A page of our own in the frame of every other page, the title and subtitle
; in the header and the page below them, in place of MUI's finish page: its
; full-height side picture made it the one page that looked like another
; program's, and the uninstaller ends on a page of this frame (un.PageFinish).
; The installation page goes on to it by itself (SetAutoClose in Section
; Install), so there is no "Completed" log screen before it, and Back and
; Cancel are off, as they were on MUI's page: nothing is left to undo.
;
; The page says one sentence, as a label, and focus starts on Run. NVDA reads
; the labels on a page as its description before the focused control, so it
; says that the program is installed and then the checkbox; the longer texts
; of the other pages are read-only fields for that reason (CreateReadOnlyText).
; Passive mode skips the page; Tauri's template hooks the MUI page with
; NSIS_HOOK_PREFINISHPAGE, which this one has no use for.
Var FinishPageRunCheckbox
Page custom PageFinish PageLeaveFinish
Function PageFinish
  Call SkipIfPassive

  !insertmacro MUI_HEADER_TEXT "$(MUI_TEXT_FINISH_TITLE)" "$(MUI_TEXT_FINISH_SUBTITLE)"
  nsDialogs::Create 1018
  Pop $0
  ${IfThen} $(^RTL) = 1 ${|} nsDialogs::SetRTL $(^RTL) ${|}

  ${NSD_CreateLabel} 0 0 100% 12u "$(finishPageText)"
  Pop $0

  ${NSD_CreateCheckbox} 0 18u 100% 12u "$(finishPageRun)"
  Pop $FinishPageRunCheckbox
  ${NSD_Check} $FinishPageRunCheckbox

  !insertmacro FinishPageButtons
  ${NSD_SetFocus} $FinishPageRunCheckbox
  nsDialogs::Show
FunctionEnd
Function PageLeaveFinish
  ${NSD_GetState} $FinishPageRunCheckbox $0
  ${If} $0 = ${BST_CHECKED}
    Call RunMainBinary
  ${EndIf}
FunctionEnd

Function RunMainBinary
  nsis_tauri_utils::RunAsUser "$INSTDIR\${MAINBINARYNAME}.exe" ""
FunctionEnd

; Uninstaller Pages
; 1. Confirm uninstall page
!include "pages\uninstall-confirm.nsh"
!define MUI_PAGE_CUSTOMFUNCTION_SHOW un.ConfirmPageShow
!define MUI_PAGE_CUSTOMFUNCTION_LEAVE un.ConfirmLeave
!define MUI_PAGE_CUSTOMFUNCTION_PRE un.SkipIfPassive
!insertmacro MUI_UNPAGE_CONFIRM

; The confirm page reads like the installer's pages with NVDA. Its text moves
; from its label into a read-only field (CreateReadOnlyText). MUI builds this
; page from a dialog resource, not with nsDialogs, so the field is made with
; CreateWindowEx, the way pages\uninstall-confirm.nsh adds its checkbox: on the
; label's rectangle, in its font, and right after it in z-order, which is the
; tab order. The label is destroyed rather than hidden: a hidden label still
; named the field, and NVDA read the text twice. Focus starts on the "Delete
; the application data" checkbox, inside the page, as on the installer's
; pages: from the Uninstall button, outside it, NVDA read the whole window
; first, the branding line twice, the header and the folder (heard
; 2026-12-08). Enter still uninstalls, without deleting the data unless the
; box was ticked. un.ConfirmShow adds that checkbox first.
;
; The folder goes into the same field, after the paragraph that announces
; it ("... from the following folder."), and the field takes the room of
; both. Left as MUI's "Uninstalling from:" label and its single-line field,
; NVDA read them as the page's description, before the checkbox (heard
; 2026-12-21, #1163). The label is destroyed like the paragraph's. The
; folder's own field is hidden rather than destroyed: it is a dialog item of
; the page, and hidden it is neither read nor a Tab stop.
Function un.ConfirmPageShow
  Call un.ConfirmShow
  Push $0
  Push $1
  Push $2
  Push $3
  Push $4
  Push $5
  Push $6
  Push $7
  ; The field's rectangle in the page's client coordinates: left, top, width,
  ; height, from the paragraph's top to the folder field's bottom
  System::Call '*(i, i, i, i) p .r0'
  System::Call 'user32::GetWindowRect(p $mui.UnConfirmPage.Text, p r0)'
  System::Call 'user32::MapWindowPoints(p 0, p $mui.UnConfirmPage, p r0, i 2)'
  System::Call '*$0(i .r1, i .r2, i .r3, i .r4)'
  System::Call 'user32::GetWindowRect(p $mui.UnConfirmPage.Directory, p r0)'
  System::Call 'user32::MapWindowPoints(p 0, p $mui.UnConfirmPage, p r0, i 2)'
  System::Call '*$0(i, i, i, i .r4)'
  System::Free $0
  IntOp $3 $3 - $1
  IntOp $4 $4 - $2
  ${NSD_GetText} $mui.UnConfirmPage.Text $5
  ${NSD_GetText} $mui.UnConfirmPage.DirectoryText $6
  ${NSD_GetText} $mui.UnConfirmPage.Directory $7
  StrCpy $5 "$5$\r$\n$6 $7"
  System::Call 'user32::CreateWindowExW(i 0, w "EDIT", w r5, i ${DEFAULT_STYLES}|${WS_TABSTOP}|${ES_MULTILINE}|${ES_READONLY}|${ES_AUTOVSCROLL}, i r1, i r2, i r3, i r4, p $mui.UnConfirmPage, p 0, p 0, p 0) p .r0'
  SendMessage $mui.UnConfirmPage.Text ${WM_GETFONT} 0 0 $5
  SendMessage $0 ${WM_SETFONT} $5 1
  ; SWP_NOSIZE | SWP_NOMOVE | SWP_NOACTIVATE
  System::Call 'user32::SetWindowPos(p r0, p $mui.UnConfirmPage.Text, i 0, i 0, i 0, i 0, i 0x13)'
  System::Call 'user32::DestroyWindow(p $mui.UnConfirmPage.Text)'
  System::Call 'user32::DestroyWindow(p $mui.UnConfirmPage.DirectoryText)'
  ShowWindow $mui.UnConfirmPage.Directory ${SW_HIDE}
  SendMessage $HWNDPARENT ${WM_NEXTDLGCTL} $DeleteAppDataCheckbox 1
  Pop $7
  Pop $6
  Pop $5
  Pop $4
  Pop $3
  Pop $2
  Pop $1
  Pop $0
FunctionEnd

; 2. Uninstalling Page
!insertmacro MUI_UNPAGE_INSTFILES

; 3. Finish page, in the frame of the installer's (PageFinish): one sentence
; as a label and the Finish button, which has focus. The uninstalling page
; goes on to it by itself (SetAutoClose in Section Uninstall), so it replaces
; the "Completed" log screen the uninstaller used to stop on. Skipped in
; passive mode and when an update runs the uninstaller, which ask nothing.
;
; With focus on Finish, outside the page, NVDA says only the button; the page
; has no control of its own to start on. Heard 2026-12-08, a field holding the
; sentence did no better: a single-line one is read as the page's description
; and again as the field, and a multi-line one keeps Enter from reaching
; Finish, since it hands Enter to its own parent, the page. The maintainer
; chose the button.
UninstPage custom un.PageFinish
Function un.PageFinish
  ${If} $PassiveMode = 1
  ${OrIf} $UpdateMode = 1
    Abort
  ${EndIf}

  !insertmacro MUI_HEADER_TEXT "$(MUI_UNTEXT_FINISH_TITLE)" "$(MUI_UNTEXT_FINISH_SUBTITLE)"
  nsDialogs::Create 1018
  Pop $0
  ${IfThen} $(^RTL) = 1 ${|} nsDialogs::SetRTL $(^RTL) ${|}

  ${NSD_CreateLabel} 0 0 100% 12u "$(unFinishPageText)"
  Pop $0

  !insertmacro FinishPageButtons
  GetDlgItem $0 $HWNDPARENT 1
  ${NSD_SetFocus} $0
  nsDialogs::Show
FunctionEnd

;Languages
; PageReinstall reads the misspelled `choowHowToInstall` as a fallback, and makensis warns
; about a language string that is read but never set, so default it to an empty string for
; every language. This runs before the language files are included, so a custom language
; file that only defines the old spelling overrides the default and the fallback shows its
; text. `0` as the language id means the language inserted right above.
; TODO: remove the `choowHowToInstall` fallback in a future major version
{{#each languages}}
!insertmacro MUI_LANGUAGE "{{this}}"
LangString choowHowToInstall 0 ""
{{/each}}
!insertmacro MUI_RESERVEFILE_LANGDLL
{{#each language_files}}
  !include "{{this}}"
{{/each}}

; The privacy page's strings (PagePrivacy). Tauri ships no text for a page of
; our own, so English lives here and Czech in frontend/src-tauri/windows/Czech.nsh.
LangString privacyPageTitle ${LANG_ENGLISH} "Privacy"
LangString privacyPageSubtitle ${LANG_ENGLISH} "What ${PRODUCTNAME} sends over the network."
LangString privacyPageText ${LANG_ENGLISH} "${PRODUCTNAME} keeps your mail, contacts and passwords on this computer. It connects only to the mail servers of the accounts you add and, if you sign in with Google or Microsoft, to that provider. Images from the internet in a message load only when you allow it.$\r$\n$\r$\nWhen the application starts, it also asks GitHub whether a newer version is available. GitHub sees your IP address and the version being checked, and nothing else is sent. You can change this later in Settings, section About."
LangString privacyPolicyLink ${LANG_ENGLISH} "Read the full privacy policy"
LangString privacyPolicyUrl ${LANG_ENGLISH} "https://voxrox.org/en/privacy/"
LangString updateStartupCheck ${LANG_ENGLISH} "Check for updates when the application starts"
; The finish pages' strings (PageFinish, un.PageFinish); their headers are
; MUI's own, the ones its installing and uninstalling pages end with.
LangString finishPageText ${LANG_ENGLISH} "${PRODUCTNAME} has been installed on your computer."
LangString finishPageRun ${LANG_ENGLISH} "&Run ${PRODUCTNAME}"
LangString finishPageButton ${LANG_ENGLISH} "&Finish"
LangString unFinishPageText ${LANG_ENGLISH} "${PRODUCTNAME} has been uninstalled from your computer."

Function .onInit
  ${GetParameters} $InstallerArgs
  ${GetOptions} $InstallerArgs "/P" $PassiveMode
  ${IfNot} ${Errors}
    StrCpy $PassiveMode 1
  ${EndIf}

  ${GetOptions} $InstallerArgs "/NS" $NoShortcutMode
  ${IfNot} ${Errors}
    StrCpy $NoShortcutMode 1
  ${EndIf}

  ${GetOptions} $InstallerArgs "/UPDATE" $UpdateMode
  ${IfNot} ${Errors}
    StrCpy $UpdateMode 1
  ${EndIf}

  !if "${DISPLAYLANGUAGESELECTOR}" == "true"
    !insertmacro MUI_LANGDLL_DISPLAY
  !endif

  !insertmacro SetContext

  ; Start menu page is always skipped, but $AppStartMenuFolder is still
  ; referenced by CreateOrUpdateStartMenuShortcut — initialize it from the
  ; fixed STARTMENUFOLDER value.
  !if "${STARTMENUFOLDER}" != ""
    StrCpy $AppStartMenuFolder "${STARTMENUFOLDER}"
  !endif

  ${If} $INSTDIR != "${PLACEHOLDER_INSTALL_DIR}"
    ; Remember the install dir passed with `/D=`,
    ; `MULTIUSER_INIT` overwrites $INSTDIR when install mode is `both`
    StrCpy $CmdLineInstallDir $INSTDIR
  ${Else}
    ; Set default install location
    !if "${INSTALLMODE}" == "perMachine"
      ${If} ${RunningX64}
        !if "${ARCH}" == "x64"
          StrCpy $INSTDIR "$PROGRAMFILES64\${INSTALLDIRSUBPATH}"
        !else if "${ARCH}" == "arm64"
          StrCpy $INSTDIR "$PROGRAMFILES64\${INSTALLDIRSUBPATH}"
        !else
          StrCpy $INSTDIR "$PROGRAMFILES32\${INSTALLDIRSUBPATH}"
        !endif
      ${Else}
        StrCpy $INSTDIR "$PROGRAMFILES\${INSTALLDIRSUBPATH}"
      ${EndIf}
    !else if "${INSTALLMODE}" == "currentUser"
      StrCpy $INSTDIR "$LOCALAPPDATA\${INSTALLDIRSUBPATH}"
    !endif

    Call RestorePreviousInstallLocation
  ${EndIf}


  !if "${INSTALLMODE}" == "both"
    !insertmacro MULTIUSER_INIT
  !endif

  ; Abort downgrades if they are disabled, in the modes that skip the reinstall page choice:
  ; silent, passive and update
  !if "${ALLOWDOWNGRADES}" == "false"
  ${If} ${Silent}
  ${OrIf} $PassiveMode = 1
  ${OrIf} $UpdateMode = 1
    ; Compare with the same installation the reinstall page would: a WiX one first
    Call FindWixInstall
    ${If} $WixSearchResult != ""
      ReadRegStr $ExistingVersion HKLM "$WixSearchResult" "DisplayVersion"
    ${Else}
      ReadRegStr $ExistingVersion SHCTX "${UNINSTKEY}" "DisplayVersion"
    ${EndIf}
    nsis_tauri_utils::SemverCompare "${VERSION}" $ExistingVersion
    Pop $VersionCompareResult
    ; If downgrading
    ${If} $VersionCompareResult = -1
      ${If} ${Silent}
        !insertmacro WriteErrorToConsole "$(silentDowngrades)"
      ${Else}
        MessageBox MB_ICONSTOP "$(silentDowngrades)"
      ${EndIf}
      Abort
    ${EndIf}
  ${EndIf}
  !endif
FunctionEnd

; Sections run in the order they are declared,
; so this has to stay above `Section Install`
!include "webview2.nsh"

; Size of the installation in KB and the amount of files and directories
; it contains, only the size is used but `${GetSize}` needs all three
Var InstalledSize
Var InstalledFileCount
Var InstalledDirCount

Section Install
  SetOutPath $INSTDIR

  !ifmacrodef NSIS_HOOK_PREINSTALL
    !insertmacro NSIS_HOOK_PREINSTALL
  !endif

  !insertmacro CheckIfAppIsRunning "$INSTDIR\${MAINBINARYNAME}.exe" "${PRODUCTNAME}"
  !insertmacro CheckIfSidecarIsRunning

  ; An update writes over the installed version in place, so a file that
  ; version had and this one does not would stay. The backend jar carries its
  ; version in its name, so each update would leave the previous jar in app\,
  ; and the uninstaller, which deletes only the files of the version it came
  ; with, would leave it as well. app\ and runtime\ hold nothing but the
  ; sidecar's image, so they are emptied before this version's go in; only
  ; where the sidecar launcher marks an installation of ours, never in a
  ; directory that merely has folders of those names.
  ${If} ${FileExists} "$INSTDIR\${SIDECARBINARYNAME}.exe"
    RMDir /r "$INSTDIR\app"
    RMDir /r "$INSTDIR\runtime"
  ${EndIf}

  ; Copy main executable
  File "${MAINBINARYSRCPATH}"

  ; Copy resources
  {{#each resources_dirs}}
    CreateDirectory "$INSTDIR\\{{this}}"
  {{/each}}
  {{#each resources}}
    File /a "/oname={{this.[1]}}" "{{no-escape @key}}"
  {{/each}}

  ; Copy external binaries
  {{#each binaries}}
    File /a "/oname={{this}}" "{{no-escape @key}}"
  {{/each}}

  ; Create file associations
  {{#each file_associations as |association| ~}}
    {{#each association.ext as |ext| ~}}
      {{#with (association-description association.description ext) as |description| ~}}
         !insertmacro APP_ASSOCIATE "{{ext}}" "{{or association.name ext}}" "{{description}}" "$\"$INSTDIR\${MAINBINARYNAME}.exe$\",0" "Open with ${PRODUCTNAME}" "$\"$INSTDIR\${MAINBINARYNAME}.exe$\" $\"%1$\""
      {{/with}}
    {{/each}}
  {{/each}}

  ; Register deep links
  {{#each deep_link_protocols as |protocol| ~}}
    WriteRegStr SHCTX "Software\Classes\\{{protocol}}" "URL Protocol" ""
    WriteRegStr SHCTX "Software\Classes\\{{protocol}}" "" "URL:${BUNDLEID} protocol"
    WriteRegStr SHCTX "Software\Classes\\{{protocol}}\DefaultIcon" "" "$\"$INSTDIR\${MAINBINARYNAME}.exe$\",0"
    WriteRegStr SHCTX "Software\Classes\\{{protocol}}\shell\open\command" "" "$\"$INSTDIR\${MAINBINARYNAME}.exe$\" $\"%1$\""
  {{/each}}

  ; Create uninstaller
  WriteUninstaller "$INSTDIR\uninstall.exe"

  ; Save $INSTDIR in registry for future installations
  WriteRegStr SHCTX "${MANUPRODUCTKEY}" "" $INSTDIR

  ; The privacy page's answer. Written only when the page was shown: a silent,
  ; passive or /UPDATE run asked nothing, so it keeps an earlier answer, and
  ; with none the application stays on its default.
  ${If} $UpdateCheckChoice != ""
    WriteRegDWORD HKCU "${UPDATECHECKKEY}" "${UPDATECHECKVALUE}" $UpdateCheckChoice
  ${EndIf}

  !if "${INSTALLMODE}" == "both"
    ; Save install mode to be selected by default for the next installation such as updating
    ; or when uninstalling
    WriteRegStr SHCTX "${UNINSTKEY}" $MultiUser.InstallMode 1
  !endif

  ; Remove old main binary if it doesn't match new main binary name
  ReadRegStr $OldMainBinaryName SHCTX "${UNINSTKEY}" "MainBinaryName"
  ${If} $OldMainBinaryName != ""
  ${AndIf} $OldMainBinaryName != "${MAINBINARYNAME}.exe"
    Delete "$INSTDIR\$OldMainBinaryName"
  ${EndIf}

  ; Save current MAINBINARYNAME for future updates
  WriteRegStr SHCTX "${UNINSTKEY}" "MainBinaryName" "${MAINBINARYNAME}.exe"

  ; Registry information for add/remove programs
  WriteRegStr SHCTX "${UNINSTKEY}" "DisplayName" "${PRODUCTNAME}"
  WriteRegStr SHCTX "${UNINSTKEY}" "DisplayIcon" "$\"$INSTDIR\${MAINBINARYNAME}.exe$\""
  WriteRegStr SHCTX "${UNINSTKEY}" "DisplayVersion" "${VERSION}"
  WriteRegStr SHCTX "${UNINSTKEY}" "Publisher" "${MANUFACTURER}"
  WriteRegStr SHCTX "${UNINSTKEY}" "InstallLocation" "$\"$INSTDIR$\""
  WriteRegStr SHCTX "${UNINSTKEY}" "UninstallString" "$\"$INSTDIR\uninstall.exe$\""
  WriteRegDWORD SHCTX "${UNINSTKEY}" "NoModify" "1"
  WriteRegDWORD SHCTX "${UNINSTKEY}" "NoRepair" "1"

  ${GetSize} "$INSTDIR" "/M=uninstall.exe /S=0K /G=0" $InstalledSize $InstalledFileCount $InstalledDirCount
  IntOp $InstalledSize $InstalledSize + ${ESTIMATEDSIZE}
  IntFmt $InstalledSize "0x%08X" $InstalledSize
  WriteRegDWORD SHCTX "${UNINSTKEY}" "EstimatedSize" "$InstalledSize"

  !if "${HOMEPAGE}" != ""
    WriteRegStr SHCTX "${UNINSTKEY}" "URLInfoAbout" "${HOMEPAGE}"
    WriteRegStr SHCTX "${UNINSTKEY}" "URLUpdateInfo" "${HOMEPAGE}"
    WriteRegStr SHCTX "${UNINSTKEY}" "HelpLink" "${HOMEPAGE}"
  !endif

  ; Create start menu shortcut
  !insertmacro MUI_STARTMENU_WRITE_BEGIN Application
    Call CreateOrUpdateStartMenuShortcut
  !insertmacro MUI_STARTMENU_WRITE_END

  ; Always create the desktop shortcut. CreateOrUpdateDesktopShortcut still
  ; respects /NS (NoShortcutMode) and /UPDATE flags internally.
  Call CreateOrUpdateDesktopShortcut

  !ifmacrodef NSIS_HOOK_POSTINSTALL
    !insertmacro NSIS_HOOK_POSTINSTALL
  !endif

  ; Go on from this page by itself: to the finish page, or in passive mode,
  ; which skips that page, out of the installer
  SetAutoClose true
SectionEnd

; Arguments passed with the `/ARGS` flag,
; forwarded to the app when it is started by the installer
Var LaunchArgs

Function .onInstSuccess
  ; Check for `/R` flag only in silent and passive installers because
  ; GUI installer has a toggle for the user to (re)start the app
  ${If} $PassiveMode = 1
  ${OrIf} ${Silent}
    ${GetParameters} $InstallerArgs
    ${GetOptions} $InstallerArgs "/R" $LaunchArgs
    ${IfNot} ${Errors}
      ${GetOptions} $InstallerArgs "/ARGS" $LaunchArgs
      nsis_tauri_utils::RunAsUser "$INSTDIR\${MAINBINARYNAME}.exe" "$LaunchArgs"
    ${EndIf}
  ${EndIf}
FunctionEnd

Function un.onInit
  !insertmacro SetContext

  !if "${INSTALLMODE}" == "both"
    !insertmacro MULTIUSER_UNINIT
  !endif

  ; Mirror the installer's language behavior: when the language selector is
  ; disabled, no choice is ever stored in registry, so MUI_UNGETLANGUAGE would
  ; pop up a language selection dialog here. Skip it and let NSIS auto-detect
  ; the language from the Windows locale, exactly like the installer does.
  !if "${DISPLAYLANGUAGESELECTOR}" == "true"
    !insertmacro MUI_UNGETLANGUAGE
  !endif

  ${un.GetParameters} $InstallerArgs
  ${GetOptions} $InstallerArgs "/P" $PassiveMode
  ${IfNot} ${Errors}
    StrCpy $PassiveMode 1
  ${EndIf}

  ${GetOptions} $InstallerArgs "/UPDATE" $UpdateMode
  ${IfNot} ${Errors}
    StrCpy $UpdateMode 1
  ${EndIf}

  ; Delete app data without user interaction (e.g. in silent or passive mode),
  ; also pre-checks the `Delete app data` check box in interactive mode
  ${GetOptions} $InstallerArgs "/DELETEAPPDATA" $DeleteAppDataCheckboxState
  ${IfNot} ${Errors}
    StrCpy $DeleteAppDataCheckboxState 1
  ${EndIf}
FunctionEnd

{{#if deep_link_protocols}}
; Command a deep link protocol is registered to open,
; used to check whether the protocol belongs to this app
Var DeepLinkCommand
{{/if}}

Section Uninstall

  !ifmacrodef NSIS_HOOK_PREUNINSTALL
    !insertmacro NSIS_HOOK_PREUNINSTALL
  !endif

  !insertmacro CheckIfAppIsRunning "$INSTDIR\${MAINBINARYNAME}.exe" "${PRODUCTNAME}"
  !insertmacro CheckIfSidecarIsRunning

  ; Delete the app directory and its content from disk
  ; Copy main executable
  Delete "$INSTDIR\${MAINBINARYNAME}.exe"

  ; Delete resources
  {{#each resources}}
    Delete "$INSTDIR\\{{this.[1]}}"
  {{/each}}

  ; Delete external binaries
  {{#each binaries}}
    Delete "$INSTDIR\\{{this}}"
  {{/each}}

  ; Delete app associations
  {{#each file_associations as |association| ~}}
    {{#each association.ext as |ext| ~}}
      !insertmacro APP_UNASSOCIATE "{{ext}}" "{{or association.name ext}}"
    {{/each}}
  {{/each}}

  ; Delete deep links
  {{#each deep_link_protocols as |protocol| ~}}
    ReadRegStr $DeepLinkCommand SHCTX "Software\Classes\\{{protocol}}\shell\open\command" ""
    ${If} $DeepLinkCommand == "$\"$INSTDIR\${MAINBINARYNAME}.exe$\" $\"%1$\""
      DeleteRegKey SHCTX "Software\Classes\\{{protocol}}"
    ${EndIf}
  {{/each}}


  ; Delete uninstaller
  Delete "$INSTDIR\uninstall.exe"

  {{#each resources_ancestors}}
  RMDir /REBOOTOK "$INSTDIR\\{{this}}"
  {{/each}}
  RMDir "$INSTDIR"

  ; INSTALLDIRSUBPATH puts the program two levels down, Programs\VoxRox\Mail,
  ; so its VoxRox folder is the app's too: remove it once it is empty, as the
  ; data folder's parent is removed below. Only by that name, and never with
  ; /r: /D= can put the program anywhere, and a folder that still holds
  ; anything stays. During an update the program folder stays, so this does
  ; nothing.
  Push $R0
  Push $R1
  ${GetParent} "$INSTDIR" $R0
  ${GetFileName} "$R0" $R1
  ${If} $R1 == "VoxRox"
    RMDir "$R0"
  ${EndIf}
  Pop $R1
  Pop $R0

  ; Remove shortcuts if not updating
  ${If} $UpdateMode <> 1
    !insertmacro DeleteAppUserModelId

    ; Remove start menu shortcut
    !insertmacro MUI_STARTMENU_GETFOLDER Application $AppStartMenuFolder
    !insertmacro IsShortcutTarget "$SMPROGRAMS\$AppStartMenuFolder\${PRODUCTNAME}.lnk" "$INSTDIR\${MAINBINARYNAME}.exe"
    Pop $ShortcutTargetMatches
    ${If} $ShortcutTargetMatches = 1
      !insertmacro UnpinShortcut "$SMPROGRAMS\$AppStartMenuFolder\${PRODUCTNAME}.lnk"
      Delete "$SMPROGRAMS\$AppStartMenuFolder\${PRODUCTNAME}.lnk"
      RMDir "$SMPROGRAMS\$AppStartMenuFolder"
    ${EndIf}
    !insertmacro IsShortcutTarget "$SMPROGRAMS\${PRODUCTNAME}.lnk" "$INSTDIR\${MAINBINARYNAME}.exe"
    Pop $ShortcutTargetMatches
    ${If} $ShortcutTargetMatches = 1
      !insertmacro UnpinShortcut "$SMPROGRAMS\${PRODUCTNAME}.lnk"
      Delete "$SMPROGRAMS\${PRODUCTNAME}.lnk"
    ${EndIf}

    ; Remove desktop shortcuts
    !insertmacro IsShortcutTarget "$DESKTOP\${PRODUCTNAME}.lnk" "$INSTDIR\${MAINBINARYNAME}.exe"
    Pop $ShortcutTargetMatches
    ${If} $ShortcutTargetMatches = 1
      !insertmacro UnpinShortcut "$DESKTOP\${PRODUCTNAME}.lnk"
      Delete "$DESKTOP\${PRODUCTNAME}.lnk"
    ${EndIf}
  ${EndIf}

  ; Remove registry information for add/remove programs
  !if "${INSTALLMODE}" == "both"
    DeleteRegKey SHCTX "${UNINSTKEY}"
  !else if "${INSTALLMODE}" == "perMachine"
    DeleteRegKey HKLM "${UNINSTKEY}"
  !else
    DeleteRegKey HKCU "${UNINSTKEY}"
  !endif

  ; Removes the Autostart entry for ${PRODUCTNAME} from the HKCU Run key if it exists.
  ; This ensures the program does not launch automatically after uninstallation if it exists.
  ; If it doesn't exist, it does nothing.
  ; We do this when not updating (to preserve the registry value on updates)
  ${If} $UpdateMode <> 1
    DeleteRegValue HKCU "Software\Microsoft\Windows\CurrentVersion\Run" "${PRODUCTNAME}"
  ${EndIf}

  ; Delete app data if the checkbox is selected
  ; and if not updating
  ${If} $DeleteAppDataCheckboxState = 1
  ${AndIf} $UpdateMode <> 1
    ; Clear the privacy page's answer, and its key once nothing else is in it
    DeleteRegValue HKCU "${UPDATECHECKKEY}" "${UPDATECHECKVALUE}"
    DeleteRegKey /ifempty HKCU "${UPDATECHECKKEY}"

    ; Clear the install location $INSTDIR from registry
    DeleteRegKey SHCTX "${MANUPRODUCTKEY}"
    DeleteRegKey /ifempty SHCTX "${MANUKEY}"

    ; Clear the install language from registry
    DeleteRegValue HKCU "${MANUPRODUCTKEY}" "Installer Language"
    DeleteRegKey /ifempty HKCU "${MANUPRODUCTKEY}"
    DeleteRegKey /ifempty HKCU "${MANUKEY}"

    SetShellVarContext current
    ; Sidecar data (SQLite DB, logs)
    RmDir /r "$LOCALAPPDATA\VoxRox\Mail"
    RMDir "$LOCALAPPDATA\VoxRox" ; remove parent only if now empty
    ; WebView2 profile (EBWebView) and Tauri app dirs keyed by bundle identifier
    RmDir /r "$LOCALAPPDATA\${BUNDLEID}"
    RmDir /r "$APPDATA\${BUNDLEID}"
  ${EndIf}

  !ifmacrodef NSIS_HOOK_POSTUNINSTALL
    !insertmacro NSIS_HOOK_POSTUNINSTALL
  !endif

  ; Go on from this page by itself: to the finish page, or in passive mode and
  ; when updating, which skip that page, out of the uninstaller
  SetAutoClose true
SectionEnd

!if "${INSTALLMODE}" == "both"
Function SetMultiUserInstallLocation
  ; MultiUser defaults to the installer's Program Files folder. Use the app's
  ; architecture when a native x64 installer contains a 32-bit application.
  !if "${ARCH}" == "x86"
    ${If} $MultiUser.InstallMode == "AllUsers"
      StrCpy $INSTDIR "$PROGRAMFILES32\${INSTALLDIRSUBPATH}"
    ${EndIf}
  !endif

  Call RestorePreviousInstallLocation
FunctionEnd
!endif

Function RestorePreviousInstallLocation
  ; Install dir passed with `/D=` takes precedence
  ${If} $CmdLineInstallDir != ""
    StrCpy $INSTDIR $CmdLineInstallDir
    Return
  ${EndIf}

  Call GetPreviousInstallLocation
  StrCmp $PreviousInstallDir "" +2 0
    StrCpy $INSTDIR $PreviousInstallDir
FunctionEnd

Function GetPreviousInstallLocation
  ; The registered uninstaller path does not depend on the publisher, which may
  ; have changed since the previous installation. Strip its surrounding quotes.
  ReadRegStr $PreviousInstallDir SHCTX "${UNINSTKEY}" "UninstallString"
  StrCpy $PreviousInstallDir $PreviousInstallDir -1 1
  ${GetParent} $PreviousInstallDir $PreviousInstallDir
FunctionEnd

Function Skip
  Abort
FunctionEnd

Function SkipIfPassive
  ${IfThen} $PassiveMode = 1  ${|} Abort ${|}
FunctionEnd
Function un.SkipIfPassive
  ${IfThen} $PassiveMode = 1  ${|} Abort ${|}
FunctionEnd
