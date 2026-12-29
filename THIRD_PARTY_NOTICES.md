# Third-party dependencies and notices

Version 0.5.0 also uses the supplied AI toolbar vector and eight site shortcut icons from the same package. The publisher confirmed permission to retain the supplied material for this release. This does not confer any rights on recipients. Linked services, artwork and brands remain the property of their respective owners.

No original APK code, signing keys, server credentials or native libraries were copied into the new app. Version 0.3.0 uses artwork from the user-provided Instant Translate v7.5.00312 APK: vector paths for the launcher and controls, assets/point, and assets/sample_manga with its supplied region metadata. Sample pages are © BubbleRead. All rights reserved. No third-party asset rights are transferred by this package. Local use only; verify rights before redistribution. AndroidX Core 1.13.1 (Apache-2.0) is used for FileProvider. Optional Ollama and the Qwen model run separately and are not included.

| Component | Version | Terms / role |
|---|---|---|
| Kotlin | 2.1.20 | Apache 2.0; language/compiler/runtime |
| Gradle | 8.11.1 | Apache 2.0; build tool |
| Android Gradle Plugin | 8.10.1 | Apache 2.0; Android build |
| ML Kit OCR (Latin/Korean/Japanese/Chinese/Devanagari) | 16.0.1 | Google API/ML Kit terms; bundled models/native OCR |
| ML Kit Translation | 17.0.3 | Google API/ML Kit terms; downloaded on-device translation models |
| ML Kit Language Identification | 17.0.6 | Google API/ML Kit terms; language detection |
| JUnit | 4.13.2 | Eclipse Public License 1.0; host tests |
| AndroidX Test runner/ext JUnit | 1.6.2 / 1.2.1 | Apache 2.0; instrumentation tests only |

Google ML Kit is not an open-source model redistribution license. Applicable SDK/model terms and transitive dependency POM licenses must be checked before distributing a production release: https://developers.google.com/ml-kit/terms and https://developers.google.com/ml-kit/android-data-disclosure . On-device inference does not imply zero SDK diagnostic/network activity. No custom analytics or advertising SDK is intentionally included; dependency review is not a network audit.

No paid API, cloud account, app store billing or subscription integration is used. Test dependencies are not part of the release runtime. This is an inventory of direct dependencies, not a complete independently audited transitive license/SBOM report.
