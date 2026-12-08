import React from 'react';
import protocolRaw from '../../PROTOCOL.md?raw';

export const ProtocolAndBuildView: React.FC<{ mode: 'protocol' | 'build' }> = ({ mode }) => {
  if (mode === 'protocol') {
    return (
      <div className="space-y-5">
        <div>
          <h1 className="text-xl font-bold text-slate-900 dark:text-slate-100">
            Host ↔ Viewer Interoperability Protocol (PROTOCOL.md)
          </h1>
          <p className="text-sm text-slate-600 dark:text-slate-400 mt-1">
            Canonical wire contract implemented by APK 1 (`ProtocolMessages.kt` &amp; `SignalingClient.kt`) for APK 2 compatibility.
          </p>
        </div>

        <div className="rounded-2xl bg-white dark:bg-slate-900 border border-slate-200 dark:border-slate-800 overflow-hidden">
          <pre className="p-5 text-xs font-mono leading-relaxed overflow-x-auto text-slate-800 dark:text-slate-200 whitespace-pre-wrap">
            {protocolRaw}
          </pre>
        </div>
      </div>
    );
  }

  return (
    <div className="space-y-6">
      <div>
        <h1 className="text-xl font-bold text-slate-900 dark:text-slate-100">
          Build, Testing &amp; Release APK Signing
        </h1>
        <p className="text-sm text-slate-600 dark:text-slate-400 mt-1">
          Reproducible Gradle commands and environment verification status for Host Screen Share.
        </p>
      </div>

      <div className="rounded-2xl bg-amber-50 dark:bg-amber-950/40 border border-amber-200 dark:border-amber-800 p-5 space-y-2">
        <h2 className="text-sm font-bold text-amber-950 dark:text-amber-100">
          Build Environment Notice
        </h2>
        <p className="text-sm text-amber-900 dark:text-amber-200 leading-relaxed">
          This web runtime container provides Node.js and Vite only (no JDK 17, Android SDK 35, or Gradle binary is installed here), so binary `.apk` compilation and Android instrumentation runs were not executed inside this container. All Kotlin sources, Gradle configurations, ProGuard rules, JUnit tests, and Compose UI tests are complete at the workspace root ready for Android Studio or CI.
        </p>
      </div>

      <div className="grid grid-cols-1 md:grid-cols-2 gap-5">
        <div className="rounded-2xl bg-white dark:bg-slate-900 border border-slate-200 dark:border-slate-800 p-5 space-y-3">
          <h2 className="text-sm font-semibold text-slate-900 dark:text-slate-100">
            1. Unit Tests &amp; Debug APK
          </h2>
          <pre className="p-3.5 rounded-xl bg-slate-950 text-slate-100 text-xs font-mono overflow-x-auto">
{`# Run JVM unit tests
./gradlew testDebugUnitTest

# Run Compose UI instrumentation tests (device/emulator)
./gradlew connectedDebugAndroidTest

# Build Debug APK
./gradlew assembleDebug
# Output: app/build/outputs/apk/debug/app-debug.apk`}
          </pre>
        </div>

        <div className="rounded-2xl bg-white dark:bg-slate-900 border border-slate-200 dark:border-slate-800 p-5 space-y-3">
          <h2 className="text-sm font-semibold text-slate-900 dark:text-slate-100">
            2. Release Signing &amp; Minified APK
          </h2>
          <pre className="p-3.5 rounded-xl bg-slate-950 text-slate-100 text-xs font-mono overflow-x-auto">
{`# Generate release upload keystore
keytool -genkeypair -v -keystore release-upload.jks \\
  -alias host-screen-share -keyalg RSA -keysize 2048 -validity 10000

# Configure keystore.properties (never commit secrets)
# storeFile=/path/to/release-upload.jks
# storePassword=...
# keyAlias=host-screen-share
# keyPassword=...

./gradlew assembleRelease
# Output: app/build/outputs/apk/release/app-release.apk`}
          </pre>
        </div>
      </div>

      <div className="rounded-2xl bg-white dark:bg-slate-900 border border-slate-200 dark:border-slate-800 p-5 space-y-3">
        <h2 className="text-sm font-semibold text-slate-900 dark:text-slate-100">
          Declared AndroidManifest Permissions (Strict Minimal Set)
        </h2>
        <div className="grid grid-cols-1 sm:grid-cols-2 lg:grid-cols-3 gap-3 text-xs">
          <div className="p-3 rounded-xl bg-slate-50 dark:bg-slate-800 border border-slate-200 dark:border-slate-700">
            <div className="font-mono font-semibold">INTERNET</div>
            <div className="text-slate-600 dark:text-slate-300 mt-1">TLS WebSocket signaling &amp; WebRTC transport.</div>
          </div>
          <div className="p-3 rounded-xl bg-slate-50 dark:bg-slate-800 border border-slate-200 dark:border-slate-700">
            <div className="font-mono font-semibold">ACCESS_NETWORK_STATE</div>
            <div className="text-slate-600 dark:text-slate-300 mt-1">Wi-Fi to cellular transition ICE restart detection.</div>
          </div>
          <div className="p-3 rounded-xl bg-slate-50 dark:bg-slate-800 border border-slate-200 dark:border-slate-700">
            <div className="font-mono font-semibold">FOREGROUND_SERVICE_MEDIA_PROJECTION</div>
            <div className="text-slate-600 dark:text-slate-300 mt-1">Android 14+ foreground capture requirement.</div>
          </div>
          <div className="p-3 rounded-xl bg-slate-50 dark:bg-slate-800 border border-slate-200 dark:border-slate-700">
            <div className="font-mono font-semibold">POST_NOTIFICATIONS</div>
            <div className="text-slate-600 dark:text-slate-300 mt-1">Visible sharing indicator &amp; Stop Sharing action.</div>
          </div>
          <div className="p-3 rounded-xl bg-slate-50 dark:bg-slate-800 border border-slate-200 dark:border-slate-700 sm:col-span-2">
            <div className="font-semibold">Explicitly Omitted</div>
            <div className="text-slate-600 dark:text-slate-300 mt-1">
              No RECORD_AUDIO, CAMERA, CONTACTS, SMS, LOCATION, ACCESSIBILITY, NOTIFICATION_LISTENER, BOOT_COMPLETED, or BATTERY_EXEMPTION.
            </div>
          </div>
        </div>
      </div>
    </div>
  );
};
