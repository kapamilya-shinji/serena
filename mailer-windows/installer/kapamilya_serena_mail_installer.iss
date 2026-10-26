; ============================================================================
; Kapamilya Serena Mail for Windows v5.0.0 — Official Inno Setup 7.x+ Installer
; Built with Inno Setup 7.1.0+ (jrsoftware/issrc Latest Commit 2527da7, 2026-10-26)
; Special Tribute: Honoring Tomato-san (福島県のトマトさん) for contributing to Inno Setup
; Author & Exclusive Copyright Owner: SHINJI SAKIYAMA (shinjisakiyama@gmail.com)
; Pillars: Bayanihan • Magna Carta • Kapamilya (Under Bantay ng Dangal)
; ============================================================================

#define MyAppName "Kapamilya Serena Mail for Windows"
#define MyAppShortName "Kapamilya Serena Mail"
#define MyAppVersion "5.0.0"
#define MyAppPublisher "SHINJI SAKIYAMA (Bayanihan • Magna Carta • Kapamilya)"
#define MyAppURL "https://kapamilya.gitlab.io"
#define MyAppExeName "KapamilyaSerenaMail.exe"

[Setup]
AppId={{9F83B412-6D54-4E82-A1B9-8C72D65F8002}
AppName={#MyAppName}
AppVersion={#MyAppVersion}
AppVerName={#MyAppName} v{#MyAppVersion}
AppPublisher={#MyAppPublisher}
AppPublisherURL={#MyAppURL}
AppSupportURL={#MyAppURL}
AppUpdatesURL={#MyAppURL}
DefaultDirName={autopf}\{#MyAppShortName}
DefaultGroupName={#MyAppShortName}
AllowNoIcons=yes
LicenseFile=..\documentation\README.txt
OutputDir=..
OutputBaseFilename=Kapamilya-Serena-Mail-Windows-Setup
Compression=lzma2/ultra64
SolidCompression=yes
WizardStyle=modern
PrivilegesRequired=admin
ArchitecturesAllowed=x64compatible
ArchitecturesInstallIn64BitMode=x64compatible
VersionInfoVersion=5.0.0.0
VersionInfoCompany={#MyAppPublisher}
VersionInfoDescription={#MyAppName} Official Inno Setup 7.x+ Installer (OpenPGP + Read Receipt + Gemma 4 — Tribute to Tomato-san of Fukushima)
VersionInfoCopyright=Copyright (c) 2026 SHINJI SAKIYAMA. All Rights Reserved.
VersionInfoProductName={#MyAppName}
VersionInfoProductVersion={#MyAppVersion}
CloseApplications=force

[Languages]
Name: "japanese"; MessagesFile: "compiler:Languages\Japanese.isl"
Name: "english"; MessagesFile: "compiler:Default.isl"

[Tasks]
Name: "desktopicon"; Description: "{cm:CreateDesktopIcon}"; GroupDescription: "{cm:AdditionalIcons}"

[Files]
; Kapamilya Installer BGM extracted into temporary folder on launch
Source: "..\waves\kapamilya_installer_music.wav"; Flags: dontcopy

; 1. Main Executable & Documentation
Source: "..\{#MyAppExeName}"; DestDir: "{app}"; Flags: ignoreversion
Source: "..\documentation\README.txt"; DestDir: "{app}\documentation"; Flags: ignoreversion
Source: "..\waves\kapamilya_installer_music.wav"; DestDir: "{app}\waves"; Flags: ignoreversion

[Icons]
Name: "{group}\{#MyAppShortName}"; Filename: "{app}\{#MyAppExeName}"; WorkingDir: "{app}"
Name: "{group}\README (ユーザーガイド)"; Filename: "{app}\documentation\README.txt"
Name: "{group}\{#MyAppShortName} のアンインストール"; Filename: "{uninstallexe}"
Name: "{autodesktop}\{#MyAppShortName}"; Filename: "{app}\{#MyAppExeName}"; WorkingDir: "{app}"; Tasks: desktopicon

[Run]
Filename: "{app}\documentation\README.txt"; Description: "README（ユーザーガイド・ショートカット一覧）を開く"; Flags: postinstall shellexec skipifsilent unchecked
Filename: "{app}\{#MyAppExeName}"; Description: "{#MyAppName} を今すぐ起動する"; Flags: nowait postinstall skipifsilent

[Code]
function PlaySoundW(pszSound: string; hmod: THandle; fdwSound: DWORD): BOOL;
  external 'PlaySoundW@winmm.dll stdcall';

procedure InitializeWizard();
begin
  ExtractTemporaryFile('kapamilya_installer_music.wav');
  // SND_FILENAME ($00020000) or SND_ASYNC ($0001) or SND_LOOP ($0008) = $00020009
  PlaySoundW(ExpandConstant('{tmp}\kapamilya_installer_music.wav'), 0, $00020009);
end;

procedure DeinitializeSetup();
begin
  PlaySoundW('', 0, 0);
end;
