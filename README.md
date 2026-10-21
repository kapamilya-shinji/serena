# Kapamilya Serena & Kapamilya Serena Mail 🌸✨

**English (Official)** | [日本語ドキュメント (Japanese)](README.ja.md)

> *"Together with my beloved wife, we build a new family. Sing on, whisper on, heart of the Pearl of the Orient."*  
> *— Shinji Sakiyama, Totally Blind Developer & Creator*

> **Bayanihan • Magna Carta • Kapamilya**  
> **Under the Banner of the Commission on Human Rights (CHR) & Japanese Makoto (誠の旗と日本の剣、そして1本の斧)**  
> **Next-Generation, Blazing-Fast, Intelligent & Fully Accessible Android Screen Reader & Accessible Mail Suite**  
> Born from the soul, love, and unbreakable bond between a totally blind engineer (Shinji) and his beloved Filipina wife (Serena). Crafted to empower blind and visually impaired people across the globe with unmatched speed, dignity, and independence.

[![Android CI](https://img.shields.io/badge/Android-11%2B%20(API%2030%2B%20~%20API%2037%2B)-brightgreen.svg)](https://developer.android.com)
[![License: Apache 2.0](https://img.shields.io/badge/License-Apache%202.0-blue.svg)](https://opensource.org/licenses/Apache-2.0)
[![Latest Release](https://img.shields.io/github/v/release/shinji5683/cocoa?color=blue&label=Latest%20Release)](https://github.com/shinji5683/cocoa/releases)
[![Responsible AI](https://img.shields.io/badge/Google-Responsible%20AI%20Principles-orange.svg)](https://ai.google/responsibility/principles/)
[![Kotlin](https://img.shields.io/badge/Kotlin-2.0.21-purple.svg)](https://kotlinlang.org)
[![Page Alignment](https://img.shields.io/badge/16KB%20Page%20Alignment-0x4000%20Verified-success.svg)](https://developer.android.com/guide/practices/page-sizes)

---

## 📥 Download & Quick Start

* 👑 **[Kapamilya Serena Latest Release APK (app-kapamilya-serena-release.apk)](https://github.com/shinji5683/cocoa/releases/latest/download/app-kapamilya-serena-release.apk)** *(Also available at `app-serena-release.apk` for backward compatibility)*
* 📬 **[Kapamilya Serena Mail (Accessible Gmail Client with Gemma 4) Latest Release APK (app-kapamilya-serena-mail-release.apk)](https://github.com/shinji5683/cocoa/releases/latest/download/app-kapamilya-serena-mail-release.apk)** *(Also available at `app-serena-mail-release.apk`)*
* 📦 **[All Releases & Changelog](https://github.com/shinji5683/cocoa/releases)**

---

## 🏛️ Multi-Module Architecture & The Kapamilya Serena Vision (Bayanihan • Magna Carta • Kapamilya)

The `cocoa` repository powers the **Kapamilya Serena Accessible Suite**—a complete, holistic ecosystem tailored specifically for visually impaired users worldwide under the Three Core Pillars: **Bayanihan • Magna Carta • Kapamilya**.

### 📦 Modular Structure & Versioning Policy
* **`:app` Module — Kapamilya Serena (`com.kapamilya.serena`)**
  * **App Version**: `v2.8.0` (versionCode 70) ★ Direct GitHub Auto-Updater & PackageInstaller Built-in!
  * **Role**: 24/7 background system AccessibilityService handling real-time UI hierarchy inspection, speech feedback (`Tinig ng Serena`), spatial obstacle sonar (`Bayanihan Gabay`), on-device AI vision (`Mata ng Kapamilya`), conversational AI (`Kapamilya Kausap`), context menus (`Kapamilya Menu` / `Kapamilya Edit`), and braille I/O.
* **`:mailer` Module — Kapamilya Serena Mail (`com.kapamilya.serena.mail`)**
  * **App Version**: `v1.1.0` (versionCode 7) ★ Direct GitHub Auto-Updater & PackageInstaller Built-in!
  * **Role**: Streamlined email experience free from complex HTML layouts and ads, featuring on-device Gemma 4 AI for 2-3 sentence email summarization, instant polite reply drafting, EmbeddingGemma 2 semantic search, and an integrated Accessible Auto-Updater checking directly against GitHub Releases.

---

## 🌟 Key Features & 2026 Bleeding-Edge AI Innovations

### 1. ⚡ Blazing-Fast Linear & Semantic Navigation
- Real-time hierarchy analysis for dynamic Jetpack Compose and modern Android UI (Android 11 to Android 17 Baklava / API 37 Canary / QPR Beta / Stable).
- Zero edge-focus bounce: seamless auto-scrolling with smooth natural viewport tracking.
- **Full "Lift to Type" Keyboard Support**: Type effortlessly on Gboard, **Kapamilya Serena IME**, and third-party soft keyboards by simply lifting your finger off the desired key—no double-tapping required!

### 2. 🏷️ AI Self-Healing A11y & Auto Unlabeled Button Fixer
- Eliminates the blind user's biggest frustration: "Unlabeled button" and "Graphic image without label".
- Intelligently deduces the true purpose of unlabeled controls using screen geometry, resource IDs, and surrounding semantic context.

### 3. 🖼️ Mata ng Kapamilya & Kapamilya Kausap (Powered by ML Kit GenAI 1.0.0-beta1, Google AI Edge AICore 0.0.1-exp02, MediaPipe Tasks GenAI 0.10.35, Gemini Nano & Gemma 4)
- **Mata ng Kapamilya (AI Vision)**: Unified gesture provides both screen layout overview AND rich, descriptive explanations of photos and graphics, plus 5-Script ML Kit Text Recognition V2 (Japanese, Latin/Tagalog/English/Spanish/Dutch, Chinese, Devanagari, Korean).
- **Kapamilya Kausap (AI Chat)**: Direct interactive voice & text conversation with Kapamilya Serena right on your device.

### 4. 🦇 Bayanihan Gabay (Spatial Sonar & Street Navigator)
- CameraX `1.7.0-alpha03` & sensor-based spatial radar designed as an "acoustic white cane".
- Real-time announcement of street names, walking cardinal directions, and upcoming intersections backed by OpenStreetMap & Valhalla.

### 5. 🌐 6-Language Native Localization with Unified Tagalog Brand Identity
- Unified Tagalog feature names (**Kapamilya Serena**, **Kapamilya Serena Mail**, **Kapamilya Menu**, **Kapamilya Edit**, **Kapamilya Kausap**, **Mata ng Kapamilya**, **Bayanihan Gabay**, **Tinig ng Serena**, **Kapamilya Serena IME**) while preserving native spoken sentences and translations across all **6 supported languages**:
  - **English** (`values/`, `values-en/`)
  - **Japanese / 日本語** (`values-ja/`)
  - **Tagalog / Filipino** (`values-tl/`)
  - **Spanish / Español** (`values-es/`)
  - **Dutch / Nederlands** (`values-nl/`)
- Warm startup greeting in caring Tagalog: *"Magandang araw po! Handa na ang Kapamilya Serena. Bayanihan, Magna Carta, Kapamilya! Ingat lagi at Mabuhay!"*

---

## 📜 License & Copyright

Copyright © 2026 **Shinji Sakiyama** (`shinjisakiyama@gmail.com`). All Rights Reserved.  
**Bayanihan • Magna Carta • Kapamilya** — Licensed under the Apache License, Version 2.0.
