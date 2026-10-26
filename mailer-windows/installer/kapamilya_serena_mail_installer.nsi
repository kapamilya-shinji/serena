; ============================================================================
; Kapamilya Serena Mail for Windows v5.0.0 — Official NSIS v3.13 Installer
; Nullsoft Scriptable Install System (NSIS v3.13)
; Author & Exclusive Copyright Owner: SHINJI SAKIYAMA (shinjisakiyama@gmail.com)
; Pillars: Bayanihan • Magna Carta • Kapamilya (Under Bantay ng Dangal)
; ============================================================================

Unicode True
!include "MUI2.nsh"
!include "x64.nsh"

!define APP_NAME "Kapamilya Serena Mail for Windows"
!define APP_VERSION "5.0.0"
!define APP_PUBLISHER "SHINJI SAKIYAMA (Bayanihan • Magna Carta • Kapamilya)"
!define APP_URL "https://kapamilya.gitlab.io"
!define APP_EXE "KapamilyaSerenaMail.exe"
!define UNINSTALL_KEY "Software\Microsoft\Windows\CurrentVersion\Uninstall\KapamilyaSerenaMail"

Name "${APP_NAME} v${APP_VERSION}"
OutFile "..\Kapamilya-Serena-Mail-Windows-Setup.exe"
InstallDir "$PROGRAMFILES64\Kapamilya Serena Mail"
InstallDirRegKey HKLM "${UNINSTALL_KEY}" "InstallLocation"
RequestExecutionLevel admin
BrandingText "${APP_NAME} v${APP_VERSION} — Bayanihan • Magna Carta • Kapamilya"

!define MUI_ABORTWARNING
!define MUI_WELCOMEPAGE_TITLE "${APP_NAME} v${APP_VERSION} セットアップへようこそ"
!define MUI_WELCOMEPAGE_TEXT "Maligayang pagdating sa ating tahanan!$\r$\n$\r$\nこのウィザードは、${APP_NAME} v${APP_VERSION}（Gmail OAuth2・RFC 6154 7フォルダ・OpenPGP電子署名送受信・開封確認通知 MDN 送受信・Gemma 4 AI搭載メールクライアント）を PC にインストールします。"

!define MUI_FINISHPAGE_RUN "$INSTDIR\${APP_EXE}"
!define MUI_FINISHPAGE_RUN_TEXT "${APP_NAME} を今すぐ起動する"
!define MUI_FINISHPAGE_SHOWREADME "$INSTDIR\documentation\README.txt"
!define MUI_FINISHPAGE_SHOWREADME_TEXT "README（ユーザーガイド・ショートカット一覧）を開く"

!insertmacro MUI_PAGE_WELCOME
!insertmacro MUI_PAGE_LICENSE "..\documentation\README.txt"
!insertmacro MUI_PAGE_DIRECTORY
!insertmacro MUI_PAGE_INSTFILES
!insertmacro MUI_PAGE_FINISH

!insertmacro MUI_UNPAGE_CONFIRM
!insertmacro MUI_UNPAGE_INSTFILES

!insertmacro MUI_LANGUAGE "Japanese"
!insertmacro MUI_LANGUAGE "English"

VIProductVersion "5.0.0.0"
VIAddVersionKey /LANG=${LANG_JAPANESE} "ProductName" "${APP_NAME}"
VIAddVersionKey /LANG=${LANG_JAPANESE} "CompanyName" "${APP_PUBLISHER}"
VIAddVersionKey /LANG=${LANG_JAPANESE} "LegalCopyright" "Copyright (c) 2026 SHINJI SAKIYAMA. All Rights Reserved."
VIAddVersionKey /LANG=${LANG_JAPANESE} "FileDescription" "${APP_NAME} Official NSIS v3.13 Installer"
VIAddVersionKey /LANG=${LANG_JAPANESE} "FileVersion" "${APP_VERSION}"
VIAddVersionKey /LANG=${LANG_JAPANESE} "ProductVersion" "${APP_VERSION}"

Section "Kapamilya Serena Mail Core (OpenPGP + Read Receipt + Gemma 4)" SecMain
  SectionIn RO
  nsExec::ExecToLog 'taskkill /F /IM "${APP_EXE}"'

  SetOutPath "$INSTDIR"
  File "..\${APP_EXE}"

  SetOutPath "$INSTDIR\documentation"
  File "..\documentation\README.txt"

  SetOutPath "$INSTDIR"
  WriteUninstaller "$INSTDIR\uninstall.exe"

  WriteRegStr HKLM "${UNINSTALL_KEY}" "DisplayName" "${APP_NAME}"
  WriteRegStr HKLM "${UNINSTALL_KEY}" "DisplayVersion" "${APP_VERSION}"
  WriteRegStr HKLM "${UNINSTALL_KEY}" "Publisher" "${APP_PUBLISHER}"
  WriteRegStr HKLM "${UNINSTALL_KEY}" "URLInfoAbout" "${APP_URL}"
  WriteRegStr HKLM "${UNINSTALL_KEY}" "InstallLocation" "$INSTDIR"
  WriteRegStr HKLM "${UNINSTALL_KEY}" "DisplayIcon" "$INSTDIR\${APP_EXE}"
  WriteRegStr HKLM "${UNINSTALL_KEY}" "UninstallString" '"$INSTDIR\uninstall.exe"'
  WriteRegStr HKLM "${UNINSTALL_KEY}" "QuietUninstallString" '"$INSTDIR\uninstall.exe" /S'
  WriteRegDWORD HKLM "${UNINSTALL_KEY}" "NoModify" 1
  WriteRegDWORD HKLM "${UNINSTALL_KEY}" "NoRepair" 1

  CreateDirectory "$SMPROGRAMS\Kapamilya Serena Mail"
  CreateShortCut "$SMPROGRAMS\Kapamilya Serena Mail\Kapamilya Serena Mail.lnk" "$INSTDIR\${APP_EXE}" "" "$INSTDIR\${APP_EXE}" 0
  CreateShortCut "$SMPROGRAMS\Kapamilya Serena Mail\README (ユーザーガイド).lnk" "$INSTDIR\documentation\README.txt"
  CreateShortCut "$SMPROGRAMS\Kapamilya Serena Mail\アンインストール.lnk" "$INSTDIR\uninstall.exe"
  CreateShortCut "$DESKTOP\Kapamilya Serena Mail.lnk" "$INSTDIR\${APP_EXE}" "" "$INSTDIR\${APP_EXE}" 0
SectionEnd

Section "Uninstall"
  nsExec::ExecToLog 'taskkill /F /IM "${APP_EXE}"'
  Delete "$DESKTOP\Kapamilya Serena Mail.lnk"
  RMDir /r "$SMPROGRAMS\Kapamilya Serena Mail"
  RMDir /r "$INSTDIR"
  DeleteRegKey HKLM "${UNINSTALL_KEY}"
SectionEnd
