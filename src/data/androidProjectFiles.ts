import readmeRaw from '../../README.md?raw';
import protocolRaw from '../../PROTOCOL.md?raw';
import testPlanRaw from '../../MANUAL_TEST_PLAN.md?raw';
import settingsGradleRaw from '../../settings.gradle.kts?raw';
import rootBuildGradleRaw from '../../build.gradle.kts?raw';
import libsVersionsRaw from '../../gradle/libs.versions.toml?raw';
import appBuildGradleRaw from '../../app/build.gradle.kts?raw';
import manifestRaw from '../../app/src/main/AndroidManifest.xml?raw';
import sessionModelsRaw from '../../app/src/main/java/com/hostscreenshare/domain/model/SessionModels.kt?raw';
import keystoreCryptoRaw from '../../app/src/main/java/com/hostscreenshare/security/KeystoreCryptoManager.kt?raw';
import pairingValidatorRaw from '../../app/src/main/java/com/hostscreenshare/security/PairingValidator.kt?raw';
import redactingLoggerRaw from '../../app/src/main/java/com/hostscreenshare/security/RedactingLogger.kt?raw';
import secureStorageRaw from '../../app/src/main/java/com/hostscreenshare/data/persistence/SecureStorage.kt?raw';
import protocolMessagesRaw from '../../app/src/main/java/com/hostscreenshare/network/ProtocolMessages.kt?raw';
import signalingClientRaw from '../../app/src/main/java/com/hostscreenshare/network/SignalingClient.kt?raw';
import webRtcTransportRaw from '../../app/src/main/java/com/hostscreenshare/network/WebRtcTransport.kt?raw';
import mediaCodecInspectorRaw from '../../app/src/main/java/com/hostscreenshare/capture/MediaCodecCapabilityInspector.kt?raw';
import screenCaptureEngineRaw from '../../app/src/main/java/com/hostscreenshare/capture/ScreenCaptureEngine.kt?raw';
import adaptiveBitrateRaw from '../../app/src/main/java/com/hostscreenshare/capture/AdaptiveBitrateController.kt?raw';
import foregroundServiceRaw from '../../app/src/main/java/com/hostscreenshare/service/ScreenShareForegroundService.kt?raw';
import stateMachineRaw from '../../app/src/main/java/com/hostscreenshare/session/SessionStateMachine.kt?raw';
import sessionManagerRaw from '../../app/src/main/java/com/hostscreenshare/session/SessionManager.kt?raw';
import mainActivityRaw from '../../app/src/main/java/com/hostscreenshare/MainActivity.kt?raw';
import mainHostScreenRaw from '../../app/src/main/java/com/hostscreenshare/ui/screens/MainHostScreen.kt?raw';
import pairingScreenRaw from '../../app/src/main/java/com/hostscreenshare/ui/screens/PairingScreen.kt?raw';
import onboardingScreenRaw from '../../app/src/main/java/com/hostscreenshare/ui/screens/OnboardingScreen.kt?raw';
import manageDevicesScreenRaw from '../../app/src/main/java/com/hostscreenshare/ui/screens/ManagePairedDevicesScreen.kt?raw';
import settingsScreenRaw from '../../app/src/main/java/com/hostscreenshare/ui/screens/SettingsScreen.kt?raw';
import diagnosticsScreenRaw from '../../app/src/main/java/com/hostscreenshare/ui/screens/DiagnosticsScreen.kt?raw';
import pairingTestRaw from '../../app/src/test/java/com/hostscreenshare/PairingValidatorTest.kt?raw';
import stateMachineTestRaw from '../../app/src/test/java/com/hostscreenshare/SessionStateMachineTest.kt?raw';
import adaptiveTestRaw from '../../app/src/test/java/com/hostscreenshare/AdaptiveBitrateAndRedactorTest.kt?raw';
import uiTestRaw from '../../app/src/androidTest/java/com/hostscreenshare/HostUiFlowTest.kt?raw';

export interface ProjectFileEntry {
  path: string;
  category: 'Docs' | 'Gradle & Manifest' | 'Security & Storage' | 'Capture & WebRTC' | 'Session & Service' | 'Compose UI' | 'Tests';
  language: string;
  content: string;
}

export const ANDROID_PROJECT_FILES: ProjectFileEntry[] = [
  { path: 'README.md', category: 'Docs', language: 'markdown', content: readmeRaw },
  { path: 'PROTOCOL.md', category: 'Docs', language: 'markdown', content: protocolRaw },
  { path: 'MANUAL_TEST_PLAN.md', category: 'Docs', language: 'markdown', content: testPlanRaw },
  { path: 'settings.gradle.kts', category: 'Gradle & Manifest', language: 'kotlin', content: settingsGradleRaw },
  { path: 'build.gradle.kts', category: 'Gradle & Manifest', language: 'kotlin', content: rootBuildGradleRaw },
  { path: 'gradle/libs.versions.toml', category: 'Gradle & Manifest', language: 'toml', content: libsVersionsRaw },
  { path: 'app/build.gradle.kts', category: 'Gradle & Manifest', language: 'kotlin', content: appBuildGradleRaw },
  { path: 'app/src/main/AndroidManifest.xml', category: 'Gradle & Manifest', language: 'xml', content: manifestRaw },
  { path: 'app/src/main/java/com/hostscreenshare/domain/model/SessionModels.kt', category: 'Security & Storage', language: 'kotlin', content: sessionModelsRaw },
  { path: 'app/src/main/java/com/hostscreenshare/security/KeystoreCryptoManager.kt', category: 'Security & Storage', language: 'kotlin', content: keystoreCryptoRaw },
  { path: 'app/src/main/java/com/hostscreenshare/security/PairingValidator.kt', category: 'Security & Storage', language: 'kotlin', content: pairingValidatorRaw },
  { path: 'app/src/main/java/com/hostscreenshare/security/RedactingLogger.kt', category: 'Security & Storage', language: 'kotlin', content: redactingLoggerRaw },
  { path: 'app/src/main/java/com/hostscreenshare/data/persistence/SecureStorage.kt', category: 'Security & Storage', language: 'kotlin', content: secureStorageRaw },
  { path: 'app/src/main/java/com/hostscreenshare/network/ProtocolMessages.kt', category: 'Capture & WebRTC', language: 'kotlin', content: protocolMessagesRaw },
  { path: 'app/src/main/java/com/hostscreenshare/network/SignalingClient.kt', category: 'Capture & WebRTC', language: 'kotlin', content: signalingClientRaw },
  { path: 'app/src/main/java/com/hostscreenshare/network/WebRtcTransport.kt', category: 'Capture & WebRTC', language: 'kotlin', content: webRtcTransportRaw },
  { path: 'app/src/main/java/com/hostscreenshare/capture/MediaCodecCapabilityInspector.kt', category: 'Capture & WebRTC', language: 'kotlin', content: mediaCodecInspectorRaw },
  { path: 'app/src/main/java/com/hostscreenshare/capture/ScreenCaptureEngine.kt', category: 'Capture & WebRTC', language: 'kotlin', content: screenCaptureEngineRaw },
  { path: 'app/src/main/java/com/hostscreenshare/capture/AdaptiveBitrateController.kt', category: 'Capture & WebRTC', language: 'kotlin', content: adaptiveBitrateRaw },
  { path: 'app/src/main/java/com/hostscreenshare/session/SessionStateMachine.kt', category: 'Session & Service', language: 'kotlin', content: stateMachineRaw },
  { path: 'app/src/main/java/com/hostscreenshare/session/SessionManager.kt', category: 'Session & Service', language: 'kotlin', content: sessionManagerRaw },
  { path: 'app/src/main/java/com/hostscreenshare/service/ScreenShareForegroundService.kt', category: 'Session & Service', language: 'kotlin', content: foregroundServiceRaw },
  { path: 'app/src/main/java/com/hostscreenshare/MainActivity.kt', category: 'Compose UI', language: 'kotlin', content: mainActivityRaw },
  { path: 'app/src/main/java/com/hostscreenshare/ui/screens/OnboardingScreen.kt', category: 'Compose UI', language: 'kotlin', content: onboardingScreenRaw },
  { path: 'app/src/main/java/com/hostscreenshare/ui/screens/MainHostScreen.kt', category: 'Compose UI', language: 'kotlin', content: mainHostScreenRaw },
  { path: 'app/src/main/java/com/hostscreenshare/ui/screens/PairingScreen.kt', category: 'Compose UI', language: 'kotlin', content: pairingScreenRaw },
  { path: 'app/src/main/java/com/hostscreenshare/ui/screens/ManagePairedDevicesScreen.kt', category: 'Compose UI', language: 'kotlin', content: manageDevicesScreenRaw },
  { path: 'app/src/main/java/com/hostscreenshare/ui/screens/SettingsScreen.kt', category: 'Compose UI', language: 'kotlin', content: settingsScreenRaw },
  { path: 'app/src/main/java/com/hostscreenshare/ui/screens/DiagnosticsScreen.kt', category: 'Compose UI', language: 'kotlin', content: diagnosticsScreenRaw },
  { path: 'app/src/test/java/com/hostscreenshare/PairingValidatorTest.kt', category: 'Tests', language: 'kotlin', content: pairingTestRaw },
  { path: 'app/src/test/java/com/hostscreenshare/SessionStateMachineTest.kt', category: 'Tests', language: 'kotlin', content: stateMachineTestRaw },
  { path: 'app/src/test/java/com/hostscreenshare/AdaptiveBitrateAndRedactorTest.kt', category: 'Tests', language: 'kotlin', content: adaptiveTestRaw },
  { path: 'app/src/androidTest/java/com/hostscreenshare/HostUiFlowTest.kt', category: 'Tests', language: 'kotlin', content: uiTestRaw },
];
