Unicode true
Name "Focus"
OutFile "${OUTPUT_EXE}"
InstallDir "$LOCALAPPDATA\Programs\Focus"
RequestExecutionLevel user
Icon "${FOCUS_ICON}"
UninstallIcon "${FOCUS_ICON}"

Page directory
Page instfiles
UninstPage uninstConfirm
UninstPage instfiles

Section "Install"
  SetOutPath "$INSTDIR"
  File /oname=focus.jar "${FOCUS_JAR}"
  File /oname=LICENSE "${FOCUS_LICENSE}"
  File /oname=focus.ico "${FOCUS_ICON}"
  SetOutPath "$INSTDIR\runtime"
  File /r "${JAVA_RUNTIME}\*.*"
  SetOutPath "$INSTDIR"
  WriteUninstaller "$INSTDIR\Uninstall.exe"
  CreateDirectory "$SMPROGRAMS\Focus"
  CreateShortcut "$SMPROGRAMS\Focus\Focus.lnk" "$INSTDIR\runtime\bin\javaw.exe" '-Dfocus.packaged=true -Dserver.address=127.0.0.1 -jar "$INSTDIR\focus.jar"' "$INSTDIR\focus.ico"
  CreateShortcut "$SMPROGRAMS\Focus\Uninstall Focus.lnk" "$INSTDIR\Uninstall.exe"
  WriteRegStr HKCU "Software\Microsoft\Windows\CurrentVersion\Uninstall\Focus" "DisplayName" "Focus"
  WriteRegStr HKCU "Software\Microsoft\Windows\CurrentVersion\Uninstall\Focus" "DisplayVersion" "1.0.0"
  WriteRegStr HKCU "Software\Microsoft\Windows\CurrentVersion\Uninstall\Focus" "UninstallString" '"$INSTDIR\Uninstall.exe"'
SectionEnd

Section "Uninstall"
  Delete "$SMPROGRAMS\Focus\Focus.lnk"
  Delete "$SMPROGRAMS\Focus\Uninstall Focus.lnk"
  RMDir "$SMPROGRAMS\Focus"
  Delete "$INSTDIR\focus.jar"
  Delete "$INSTDIR\focus.ico"
  Delete "$INSTDIR\LICENSE"
  RMDir /r "$INSTDIR\runtime"
  Delete "$INSTDIR\Uninstall.exe"
  RMDir "$INSTDIR"
  DeleteRegKey HKCU "Software\Microsoft\Windows\CurrentVersion\Uninstall\Focus"
SectionEnd
