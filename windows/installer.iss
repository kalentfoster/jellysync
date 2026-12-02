; JellySync for Windows installer (Inno Setup 6)
; Installs per-user (no admin prompt) to %LOCALAPPDATA%\Programs\JellySync.

#define AppVersion GetEnv("JELLYSYNC_VERSION")
#if AppVersion == ""
  #define AppVersion "0.1.0"
#endif

[Setup]
AppId={{B6A1D0E2-7C3F-4F7B-9E1A-5D2C8A9F4E10}
AppName=JellySync
AppVersion={#AppVersion}
AppVerName=JellySync {#AppVersion}
AppPublisher=JellySync
DefaultDirName={localappdata}\Programs\JellySync
DefaultGroupName=JellySync
DisableProgramGroupPage=yes
DisableDirPage=yes
PrivilegesRequired=lowest
OutputDir=..\out
OutputBaseFilename=JellySync-Setup
Compression=lzma2/max
SolidCompression=yes
ArchitecturesAllowed=x64
ArchitecturesInstallIn64BitMode=x64
SetupIconFile=JellySync\jellysync.ico
UninstallDisplayIcon={app}\JellySync.exe
UninstallDisplayName=JellySync
WizardStyle=modern
CloseApplications=force
RestartApplications=no

[Tasks]
Name: "desktopicon"; Description: "Create a desktop shortcut"; Flags: unchecked

[Files]
Source: "..\publish\*"; DestDir: "{app}"; Flags: ignoreversion recursesubdirs createallsubdirs

[Icons]
Name: "{autoprograms}\JellySync"; Filename: "{app}\JellySync.exe"
Name: "{autodesktop}\JellySync"; Filename: "{app}\JellySync.exe"; Tasks: desktopicon

[Run]
Filename: "{app}\JellySync.exe"; Description: "Open JellySync"; Flags: nowait postinstall skipifsilent

[UninstallRun]
Filename: "{cmd}"; Parameters: "/c taskkill /im JellySync.exe /f"; Flags: runhidden; RunOnceId: "StopApp"
Filename: "schtasks.exe"; Parameters: "/Delete /TN ""JellySync Nightly"" /F"; Flags: runhidden; RunOnceId: "RemoveTask"

[Registry]
Root: HKCU; Subkey: "Software\Microsoft\Windows\CurrentVersion\Run"; ValueName: "JellySync"; Flags: uninsdeletevalue dontcreatekey
