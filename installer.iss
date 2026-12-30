; Puts everything into one installer. Run by the build, with /DVersion, /DArch and /DFrom.
[Setup]
AppId={{7C1E3A52-9B0D-4C1B-8E57-2D0C6F1A94B3}
AppName=Convex
AppVersion={#Version}
AppVerName=Convex {#Version}
AppPublisher=Convex
VersionInfoVersion={#Version}
DefaultDirName={localappdata}\Programs\Convex
DisableProgramGroupPage=yes
DisableDirPage=auto
; For this person only, so it doesn't need an administrator.
PrivilegesRequired=lowest
#if Arch == "arm64"
ArchitecturesAllowed=arm64
ArchitecturesInstallIn64BitMode=arm64
#else
ArchitecturesAllowed=x64compatible
ArchitecturesInstallIn64BitMode=x64compatible
#endif
MinVersion=10.0.17763
OutputDir=installer
OutputBaseFilename=Convex-Setup-{#Version}-{#Arch}
SetupIconFile=icons\convex.ico
UninstallDisplayIcon={app}\Convex.exe
UninstallDisplayName=Convex
Compression=lzma2/max
SolidCompression=yes
LZMANumBlockThreads=4
LZMAUseSeparateProcess=yes
WizardStyle=modern
CloseApplications=force
RestartApplications=no

[InstallDelete]
; So that nothing from an older version is left mixed in with the new one.
Type: filesandordirs; Name: "{app}\engines"
Type: filesandordirs; Name: "{app}\app"
Type: filesandordirs; Name: "{app}\runtime"

[Files]
Source: "{#From}\*"; DestDir: "{app}"; Flags: recursesubdirs createallsubdirs ignoreversion

[Icons]
Name: "{autoprograms}\Convex"; Filename: "{app}\Convex.exe"
Name: "{autodesktop}\Convex"; Filename: "{app}\Convex.exe"; Tasks: desktop

[Tasks]
Name: desktop; Description: "Put Convex on the desktop"

[Run]
Filename: "{app}\Convex.exe"; Description: "Open Convex"; Flags: nowait postinstall skipifsilent

[UninstallRun]
Filename: "{sys}\taskkill.exe"; Parameters: "/f /im Convex.exe"; Flags: runhidden; RunOnceId: "Stop"
Filename: "{app}\Convex.exe"; Parameters: "--unmenu"; RunOnceId: "Menu"

[UninstallDelete]
Type: filesandordirs; Name: "{localappdata}\Convex Data"
