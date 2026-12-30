# T-Online Spamfilter (Android)

A small Android app that logs in to a T-Online mailbox over IMAP
(`secureimap.t-online.de:993`) every 15 minutes and moves mail from blocked
sender domains (by default `@t-online.de` and `@hotmail.com`) into the spam
folder on the server. Any mail app, including the T-Online app, then shows a
clean inbox.

## Get the APK

On the phone, open the [latest release](../../releases/latest) and tap
`T-OnlineFilter.apk`, then open it and allow "install unknown apps" when
Android asks. Every change to the default branch publishes a new release.

Every push also keeps the APK as a build artifact:

1. Open the **Actions** tab of this repository and click the latest green
   **Build APK** run.
2. Under **Artifacts**, download `T-OnlineFilter-apk` (a zip file).
3. Unzip it and copy `app-release.apk` to the phone (or download it on the phone
   directly), open it and allow "install unknown apps" when Android asks.

## Set up

1. In the Telekom customer centre, set an **E-Mail-Passwort** for your address
   (the normal login password usually does not work for other apps).
2. Open the app and enter your address and that password. The password is
   stored encrypted with a key from the Android Keystore.
3. Check the blocked domains, one per line.
4. Add everyone who must never be moved to the allow-list: full addresses
   (`mum@t-online.de`) or whole domains (`@example.de`). **Add your own address**
   if it is a t-online.de address.
5. Leave the spam folder empty to detect it automatically (T-Online calls it
   `Spamverdacht`), or type its exact name.
6. Tap **Save and check now** and look at the status line.
7. Allow the battery optimisation request (the app asks each time it opens
   until it is off, or tap **Turn off battery optimisation**) so Android does not stop the
   background job. On Samsung/Xiaomi phones also allow the app to run in the
   background in the phone's own battery settings.

## Learning from your spam folder

At each check the app compares the inbox and the spam folder with the last check:

* **You moved a mail into spam:** the sender's domain is added to the blocked
  domains, and a notification offers **Undo**. It takes effect from the next
  check on.
* For domains shared by many people (gmail.com, web.de, gmx.de, ...) and your
  own domain, the app asks first.
* It also asks first if you moved the mail before the app had ever seen it in
  the inbox, because then it cannot be sure that it was you.
* **You moved a mail from spam back to the inbox:** that mail stays there. If
  its domain is blocked, the app asks whether to unblock the domain, allow only
  this sender, or keep it blocked.
* Spam that T-Online sorts out by itself, and mail you delete from the spam
  folder, normally change nothing.

Allow notifications to be asked straight away. Open questions are also shown
when you open the app. The first check after installing only records what is in
the two folders.

## Widgets

Long-press the home screen, choose **Widgets** and pick one of the three
fixed sizes:

* **Spamfilter 4×1**: last result, last moved mail and a **Check now** button.
* **Spamfilter 2×1**: just the **Check now** button.
* **Spamfilter 1×1**: just a reload symbol button.

Each button checks straight away. Tapping the text of the 4×1 widget opens
the app.

## Notes

* Under **Check automatically** choose Off, every 15 or 30 minutes, every 1,
  3 or 6 hours, or once a day. 15 minutes is the shortest interval Android
  allows, and it can delay runs when the phone is in deep sleep.
* The status shows how many mails were moved in total. **Clear list**
  moves the list of recently moved mails into the history (button **History**,
  keeps the last 2000 entries), and **Reset total** sets the count
  back to 0.
* Only the sender's address is checked (the `From` header), and the allow-list
  always wins. The `From` header can be faked, so a spammer could pretend to be
  someone on the allow-list and stay in the inbox.
* Block-list entries must be real domains such as `live.de`. Entries like `de`
  or `*.de` are refused, because they would move almost every mail.
* Mail is moved, never deleted, so anything moved by mistake can be moved back
  from the spam folder.

## Build locally

Open the folder in Android Studio and run the `app` configuration, or run
`./gradlew assembleDebug`.

## Privacy and security

* The app only connects to `secureimap.t-online.de` on port 993, always
  encrypted (TLS) with the server certificate and host name checked. It has no
  analytics, ads or other network connections.
* The E-Mail-Passwort is encrypted with a key that never leaves the phone's
  Android Keystore. The address, lists and moved-mail history stay in the
  app's private storage, and so do the short fingerprints of recent mails that
  are used to notice moves.
* App data is excluded from Google backups and from phone-to-phone transfers,
  so after moving to a new phone you enter the login again.
* Nothing is written to the system log. The published APK is not debuggable.
