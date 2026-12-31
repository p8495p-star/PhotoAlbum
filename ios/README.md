# MailCloud iOS

Native SwiftUI iPhone/iPad companion for the existing MailCloud Android TV/mobile app.

## Current implementation

- Mail.ru WebDAV sign-in using an external application password, stored in the iOS Keychain.
- Cloud folder navigation, file listing, image preview and authenticated video playback.
- Multi-select image/video upload through the system Photos picker. Uploads use original provider files copied to a temporary app location; an existing remote filename is never overwritten.
- After upload, a separate confirmation offers to delete only the successfully uploaded Photos assets from the iPhone. The app asks for Photos read/write permission only when the user chooses this action. Failed uploads are not deletion candidates.
- Explicit cloud-file deletion with ETag/Last-Modified preconditions and a follow-up check that the remote file disappeared.
- Curated Monte Carlo radio catalogue, lock-screen media controls and the iOS background audio mode; reconnect attempts are scheduled after network recovery or playback stalls.
- Exact duplicate candidates grouped by size and SHA-256; users choose which remote copies to delete.
- Local error log export.
- Publishes MailCloud schema-1 UPSERT/DELETE events into the hidden .mailcloud-catalog folder, so Android/TV clients can receive iOS changes.

## Build

Open ios/MailCloud.xcodeproj in Xcode and build the MailCloud scheme for an iPhone Simulator or a connected device.

GitHub Actions builds both:
- an unsigned iOS Simulator app for simulator testing;
- an unsigned arm64 iPhone app packaged as `MailCloud-iOS-Unsigned.ipa`.

The IPA is intentionally unsigned. It is not installable on an iPhone until it is signed with a development provisioning profile. For Windows users with a free Apple ID, Sideloadly can sign and install this IPA. TestFlight and App Store distribution require the paid Apple Developer Program and App Store Connect setup.

## Install on a real iPhone from Windows (free Apple ID)

1. Open the repository on GitHub and select **Actions → Build MailCloud iOS**.
2. Select **Run workflow**, choose branch `feature/mailcloud-ios-native`, and start the workflow. A push to that branch also starts a build automatically.
3. When the run finishes successfully, open its **Artifacts** section and download `MailCloud-iOS-Unsigned-IPA`. Extract the downloaded ZIP; inside is `MailCloud-iOS-Unsigned.ipa`.
4. Install Sideloadly from the official site: https://sideloadly.io/.
5. Connect the iPhone to the Windows PC over USB, unlock it, and tap **Trust This Computer** on the iPhone. Install/enable Apple device drivers if Windows or Sideloadly asks.
6. Open Sideloadly, select the connected iPhone, drag `MailCloud-iOS-Unsigned.ipa` into the IPA field, enter your Apple ID in Sideloadly, and press **Start**. Complete Apple's two-factor sign-in prompt if requested. Do not send your Apple ID password or verification code in chat.
7. On the iPhone, enable **Settings → Privacy & Security → Developer Mode** if iOS requests it, restart and confirm. If iOS asks you to trust the developer, open **Settings → General → VPN & Device Management** and trust the Apple ID developer profile.

This project currently targets iOS 17.0 or later. A free Apple ID creates a short-lived personal development signature (typically 7 days), so the app must be re-signed/reinstalled when that profile expires. This is for your own test device, not public distribution.

## Photos privacy and deletion safety

The PHPicker system selection flow does not request full photo-library access just to choose media. The app requests read/write access only after the user separately taps “Delete uploaded originals from iPhone”. It fetches the exact PHAsset identifiers returned for the picker selection and deletes only those assets, after their uploads have succeeded.

Cloud deletion is a separate action from local Photos deletion. Removing a file from Mail.ru does not delete the iPhone original. Removing an iPhone original does not delete the cloud copy.

## Known platform differences

iOS suspends most ordinary app work after the app is backgrounded. Background audio is supported, but long-running background library scans and unattended auto-upload do not have the same execution model as Android WorkManager. This initial native target focuses on reliable user-initiated uploads/deletions and interactive cloud browsing; iOS background photo backup needs a separate design using supported background tasks and user-granted Photos access.
