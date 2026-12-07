# Offline startup and Firebase configuration

The offline journal is a separate Room database, not an unauthenticated entrance into the existing account-backed application. It does not invoke persona repositories, cloud sync, AI, overlay services or scheduler initialization. Existing background work from older signed-in sessions is not addressed by this change. No offline data is imported automatically when signing in. There is no database-level encryption, export or cross-device sync in this mode.

The complete companion still requires legitimate Firebase configuration, including an Android app matching the application ID, Google sign-in enabled, OAuth SHA certificate fingerprints for the intended signing key, Firestore and appropriate security rules. Add the project's google-services.json to app/ locally or inject it in a trusted build workflow, not a public repository. Do not embed privileged service-account credentials or shared AI keys. Keep existing data-bearing installs intact if Android rejects an update due to signing incompatibility.

Future work: isolate signed-in accounts and all background workers; validate historical Room migrations, stable test signing, explicit cloud processing and device startup. The offline journal is not a full offline AI companion.
