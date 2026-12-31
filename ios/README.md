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

GitHub Actions builds an unsigned iOS Simulator app on each push to feature/mailcloud-ios-native. That artifact is for simulator testing only; it is not an installable iPhone IPA.

To install on a real iPhone, the project must be signed with an Apple Development team in Xcode. TestFlight/App Store distribution additionally requires the corresponding Apple Developer account, signing and App Store Connect setup.

## Photos privacy and deletion safety

The PHPicker system selection flow does not request full photo-library access just to choose media. The app requests read/write access only after the user separately taps “Delete uploaded originals from iPhone”. It fetches the exact PHAsset identifiers returned for the picker selection and deletes only those assets, after their uploads have succeeded.

Cloud deletion is a separate action from local Photos deletion. Removing a file from Mail.ru does not delete the iPhone original. Removing an iPhone original does not delete the cloud copy.

## Known platform differences

iOS suspends most ordinary app work after the app is backgrounded. Background audio is supported, but long-running background library scans and unattended auto-upload do not have the same execution model as Android WorkManager. This initial native target focuses on reliable user-initiated uploads/deletions and interactive cloud browsing; iOS background photo backup needs a separate design using supported background tasks and user-granted Photos access.
