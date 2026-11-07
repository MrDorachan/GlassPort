<!-- Screens show only feature names, values and controls; explanations live here. Keep the same content as manual.ja.md. Explanations for people making add-ons go in the README. -->

# Using GlassPort

English | [日本語](manual.ja.md)

This is an unofficial app, not affiliated with Even Realities. Even Realities, Even G2 and Even Hub are trademarks or registered trademarks of Even Realities.

## Welcome guide

1. Tap **Get started**.
2. Uncheck the Even Hub plugin apps you don’t use and tap **Next**. The add-ons the checked apps need are selected.
3. Tap **Install**.
4. If you installed an add-on that needs “Notification access” (TunePort), a permission screen appears. Tap **Open Settings** and allow it (see [Allowing notification access](#allowing-notification-access)).
5. Tap **Go to Home**. GlassPort starts running.
6. On Android 13 and later, “Allow GlassPort to send you notifications?” appears. Tap **Allow**.

To allow it later, open the add-on on Home and tap **Allow**.

## Allowing notification access

Android shows the song that’s playing only to apps that are allowed “Notification access”. That’s why TunePort needs this permission.

- GlassPort reads the title, artist and album, the song length and playback position, and the player app.
- Android’s confirmation dialog lists Read your notifications, Reply to messages and Change settings. This is what Android allows with this permission. GlassPort uses only the song information above.

### Steps

1. On the permission screen, tap **Open Settings**.
2. Turn on the **Allow notification access** switch.
3. In the confirmation dialog, tap **Allow**.
4. Go back to GlassPort.

### If “App was denied access” appears

For apps installed from an APK file, Android denies this permission the first time.

1. Tap **OK** in the dialog and go back to GlassPort.
2. Tap **Open app info**.
3. Tap ⋮ at the top right, then tap **Allow restricted settings**.
4. Go back to GlassPort, tap **Open Settings**, and turn on the switch again.

## Screen layout

Switch between the three screens with the icons at the bottom. The current screen’s name is shown in English at the top.

| Icon | Screen | Name at the top |
| --- | --- | --- |
| Four squares | Home | HOME |
| List with + | Add-ons | ADD-ONS |
| Gear | Settings | SETTINGS |

## Home

Add-ons that are on are listed one per row, with what each add-on is sending now. Tap an add-on to see what it sends and which Even Hub plugin apps use it. Tap **‹ HOME** in the top bar to go back to Home.

Below the list, you see when an Even Hub plugin app last read information from GlassPort (“Read N seconds ago”). There is one time for all of GlassPort. It’s updated whenever any add-on’s URL is read.

- Tap **Manage this add-on** to open the [add-on management screen](#add-on-management-screen).
- If “Notification access” isn’t allowed, a message appears on the add-on’s screen. Tap **Allow** to open the permission screen.

## Add-ons

- Add-ons whose switch is on appear on Home and run. Add-ons whose switch is off are stopped.
- Tap an add-on’s name to open the [add-on management screen](#add-on-management-screen).
- Tap **Add add-on** to see the list of **Official add-ons**. Choose the add-on to install.
- Tap **Check for updates** to check for new versions. The app also checks automatically once a day. Updates are installed when you tap **Update**.

### Add-on management screen

- **Enabled**: the same as the switch on the Add-ons screen.
- **Type**, **Publisher**, **Version**, **Permissions**: information about the add-on.
- **Source**: where the list of add-ons was downloaded from.
- **Publisher key**: part of the SHA-256 of the publisher’s public key used to sign the add-on. Official add-ons show “official signature”.
- **What this add-on does**: the information the add-on reads and what it can do.
- **For developers**: the URLs where Even Hub plugin apps read the add-on (e.g. `GET http://127.0.0.1:8770/media`).
- **Uninstall**: deletes the add-on and its settings. Tap **Uninstall** in the confirmation dialog to delete it.

## Settings

- **GlassPort**: while it’s on, Even Hub plugin apps can read information from GlassPort. Turning it off stops all add-ons.
  - While it’s running, the notification “GlassPort is running” is shown. On Android 13 and later, you’re asked to allow notifications the first time you turn it on.
  - It starts automatically after the phone restarts.
- **Access key**: used when an Even Hub plugin app writes to GlassPort. Tap **Copy** to copy it, then set it in that app. If you tap **Reissue**, the previous access key stops working.
- **Battery optimization**: set it to “Unrestricted” so GlassPort keeps running when the screen is off.
  1. Tap **Open Settings**. A list of apps appears.
  2. Tap GlassPort.
  3. Tap **Allow background usage** and choose **Unrestricted**.
- **Developer options**: see [Developer options](#developer-options).
- **Welcome guide**: shows the welcome guide again. You can choose the Even Hub plugin apps you use again and install the add-ons they need.
- **About**: shows the version and license. Tap **Full license texts** to see the full license texts of GlassPort, the code it’s based on (TakeMotions Media Bridge), the font, and the libraries included in the app.

## Privacy

- GlassPort doesn’t send your phone’s information to outside servers. Communication with Even Hub plugin apps happens only on this phone (127.0.0.1).
- URLs that don’t need the access key (such as `/device` and `/media`) can also be read by other apps on this phone.
- The app connects to the internet to download the list of add-ons and the add-on files, and for what each add-on needs. To download the list and the files, it connects to GitHub (for official add-ons) or to the server at the location you entered. That server receives your phone’s IP address.
- Add-ons from other developers run with the same permissions as GlassPort and can also connect to the internet. Only choose publishers you trust.

## Developer options

Turn this on to install add-ons from other developers. Add-ons run on this phone as programs, so only choose publishers you trust.

1. On the Settings screen, tap **Developer options**, turn the switch on, and tap **Turn on** in the confirmation dialog.
2. On the Add-ons screen, tap **Add add-on**, and under **Add-ons from other developers** enter a GitHub repository (`owner/repo`) or the URL of a list of add-ons, then tap **Search**.
3. The publisher’s name and public key SHA-256 appear. Check that the value matches the one the publisher has published, then tap **Install** → **Register and install**.

- Registered publishers appear under **Trusted publishers**. If you remove a publisher, its add-ons are stopped.
- When Developer options are off, add-ons from other developers are stopped.
- Updates to an installed add-on are installed only when they come from the same publisher and developer as the installed version.
