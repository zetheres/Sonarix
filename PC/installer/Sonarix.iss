; Inno Setup script - builds Sonarix-Setup.exe (installer with Desktop + Start Menu icons).
#define AppName "Sonarix"
; The release workflow passes /DAppVersion=<release tag>
#ifndef AppVersion
  #define AppVersion "1.0.0"
#endif
#define AppPublisher "Zetheres Maverick"

[Setup]
AppId={{7B1E3C52-5E4A-4C0B-9B7B-5A0A0D2C51A1}
AppName={#AppName}
AppVersion={#AppVersion}
AppPublisher={#AppPublisher}
AppPublisherURL=https://github.com/zetheres
AppSupportURL=https://t.me/Zetheres
DefaultDirName={autopf}\{#AppName}
DefaultGroupName={#AppName}
DisableProgramGroupPage=yes
OutputDir=..\installer_output
OutputBaseFilename=Sonarix-Setup
SetupIconFile=..\assets\logo.ico
UninstallDisplayIcon={app}\Sonarix.exe
UninstallDisplayName={#AppName}
Compression=lzma2
SolidCompression=yes
WizardStyle=modern
PrivilegesRequired=admin
ArchitecturesInstallIn64BitMode=x64compatible
CloseApplications=yes
RestartApplications=no

[Languages]
Name: "english"; MessagesFile: "compiler:Default.isl"

[Tasks]
Name: "desktopicon"; Description: "Create a &Desktop icon"; GroupDescription: "Shortcuts:"
Name: "startupicon"; Description: "Start Sonarix when Windows starts"; GroupDescription: "Shortcuts:"; Flags: unchecked

[Files]
Source: "..\dist\Sonarix\*"; DestDir: "{app}"; Flags: ignoreversion recursesubdirs createallsubdirs

[Icons]
Name: "{group}\Sonarix"; Filename: "{app}\Sonarix.exe"; IconFilename: "{app}\Sonarix.exe"
Name: "{group}\Uninstall Sonarix"; Filename: "{uninstallexe}"
Name: "{autodesktop}\Sonarix"; Filename: "{app}\Sonarix.exe"; Tasks: desktopicon
Name: "{commonstartup}\Sonarix"; Filename: "{app}\Sonarix.exe"; Tasks: startupicon

[Run]
; Let the phone reach the PC (TCP 48000 = audio, UDP 48001 = Find PC) on every network type.
Filename: "{sys}\netsh.exe"; Parameters: "advfirewall firewall delete rule name=""Sonarix TCP"""; Flags: runhidden
Filename: "{sys}\netsh.exe"; Parameters: "advfirewall firewall delete rule name=""Sonarix UDP"""; Flags: runhidden
Filename: "{sys}\netsh.exe"; Parameters: "advfirewall firewall add rule name=""Sonarix TCP"" dir=in action=allow protocol=TCP localport=48000 profile=any"; Flags: runhidden
Filename: "{sys}\netsh.exe"; Parameters: "advfirewall firewall add rule name=""Sonarix UDP"" dir=in action=allow protocol=UDP localport=48001 profile=any"; Flags: runhidden
Filename: "{app}\Sonarix.exe"; Description: "Launch Sonarix"; Flags: nowait postinstall skipifsilent
; In-app update (silent install): start the new version again by itself.
Filename: "{app}\Sonarix.exe"; Flags: nowait runasoriginaluser; Check: IsUpdate

[UninstallRun]
Filename: "{sys}\netsh.exe"; Parameters: "advfirewall firewall delete rule name=""Sonarix TCP"""; Flags: runhidden; RunOnceId: "DelTcpRule"
Filename: "{sys}\netsh.exe"; Parameters: "advfirewall firewall delete rule name=""Sonarix UDP"""; Flags: runhidden; RunOnceId: "DelUdpRule"

[UninstallDelete]
; Removes the saved PC password and settings: a fresh install gets a brand new password.
Type: filesandordirs; Name: "{localappdata}\Sonarix"

[Code]
function IsUpdate(): Boolean;
begin
  Result := ExpandConstant('{param:UPDATE|0}') = '1';
end;
