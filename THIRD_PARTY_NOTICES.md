# Third-party dependencies and notices

Version 0.5.0 also uses the supplied AI toolbar vector and eight site shortcut icons from the same package. The publisher confirmed permission to retain the supplied material for this release. This does not confer any rights on recipients. Linked services, artwork and brands remain the property of their respective owners.

No original APK code, signing keys, server credentials or native libraries were copied into the new app. Version 0.3.0 uses artwork from the user-provided Instant Translate v7.5.00312 APK: vector paths for the launcher and controls, assets/point, and assets/sample_manga with its supplied region metadata. Sample pages are © BubbleRead. All rights reserved. No third-party asset rights are transferred by this package. Local use only; verify rights before redistribution. AndroidX Core 1.13.1 (Apache-2.0) is used for FileProvider. Models are obtained separately by the user.

| Component | Version | Terms / role |
|---|---|---|
| Kotlin | 2.4.0 | Apache 2.0; language/compiler/runtime |
| LiteRT-LM Android | 0.20.0 | Google AI Edge, Apache-2.0, on-device inference |
| D8 / R8 | 9.5.39 | Android build tools, BSD-3-Clause |
| Gradle | 8.11.1 | Apache 2.0; build tool |
| Android Gradle Plugin | 8.10.1 | Apache 2.0; Android build |
| ML Kit OCR (Latin/Korean/Japanese/Chinese/Devanagari) | 16.0.1 | Google API/ML Kit terms; bundled models/native OCR |
| ML Kit Translation | 17.0.3 | Google API/ML Kit terms; downloaded on-device translation models |
| ML Kit Language Identification | 17.0.6 | Google API/ML Kit terms; language detection |
| JUnit | 4.13.2 | Eclipse Public License 1.0; host tests |
| AndroidX Test runner/ext JUnit | 1.6.2 / 1.2.1 | Apache 2.0; instrumentation tests only |

Google ML Kit is not an open-source model redistribution license. Applicable SDK/model terms and transitive dependency POM licenses must be checked before distributing a production release: https://developers.google.com/ml-kit/terms and https://developers.google.com/ml-kit/android-data-disclosure . On-device inference does not imply zero SDK diagnostic/network activity. No custom analytics or advertising SDK is intentionally included; dependency review is not a network audit.

No paid API, cloud account, app store billing or subscription integration is used. Test dependencies are not part of the release runtime. This is an inventory of direct dependencies, not a complete independently audited transitive license/SBOM report.

## Optional on-device models in 0.7.0

Model weights are downloaded directly into app storage from Hugging Face after confirmation. No model weights are bundled in this APK. See the model cards and their licenses before reuse. Pinned file revisions, sizes and SHA-256 values are in ModelStore.kt.

- [Qwen3 4B, mixed INT4](https://huggingface.co/litert-community/Qwen3-4B)
- [TranslateGemma 4B, Android INT4 generic text conversion by barakplasma](https://huggingface.co/barakplasma/translategemma-4b-it-android-task-quantized) · [Base model](https://huggingface.co/google/translategemma-4b-it) · [Gemma Terms](https://ai.google.dev/gemma/terms)
- [Hy-MT3 1.8B, CPU INT8](https://huggingface.co/litert-community/Hy-MT3-1.8B)
- [Gemma 4 E2B](https://huggingface.co/litert-community/gemma-4-E2B-it-litert-lm)
- [LiteRT-LM](https://github.com/google-ai-edge/LiteRT-LM) · [Apache License 2.0](https://www.apache.org/licenses/LICENSE-2.0)
