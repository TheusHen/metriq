# Android release process

The release workflow is manual and builds a signed Android App Bundle after tests and lint pass. It does not publish to Google Play automatically.

## One-time signing setup

Create and back up a dedicated Android upload keystore. Store the original keystore and passwords in a secure password manager. Never commit the keystore or its passwords.

Add these GitHub Actions secrets to the repository:

- `METRIQ_KEYSTORE_BASE64`: base64-encoded keystore file
- `METRIQ_KEYSTORE_PASSWORD`: keystore password
- `METRIQ_KEY_ALIAS`: upload key alias
- `METRIQ_KEY_PASSWORD`: upload key password

Then run **Build signed Android release** from the Actions tab. It runs unit tests and lint, builds `app-release.aab`, and uploads the AAB plus SHA-256 checksum as a workflow artifact. Review and upload that artifact to the Google Play internal testing track manually.

The application ID and upload key must remain stable for all future updates. Losing the key or changing the application ID can prevent updates from reaching existing installs.

## Play Console launch checklist

- Publish `docs/PRIVACY.md` on the repository's default branch and use its public URL in the store listing. The app links to this policy from Settings.
- Complete the Play Console Data safety form to match the shipped build: local profile/diary data, Health Connect permissions and writes, Hevy API use when connected, food search terms/barcodes sent to Open Food Facts, and optional model/pack downloads. Recheck after changing dependencies or features.
- Finish the store listing, support contact, age/content declarations, app access instructions, and health-app declarations that apply to this app.
- Install the signed AAB through an internal test track. Check first install and upgrade, offline logging, food search/barcode, custom foods, backup/restore, Health Connect permission/revocation, and a real device with camera and speech recognition.
- Review crash/ANR reports and food-data attribution/licenses, then promote through the Play testing tracks before production rollout.

The repository can build a release candidate, but Play Console setup, declarations, review, and rollout require the developer account owner.
