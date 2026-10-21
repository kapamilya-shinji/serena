# Kapamilya Serena & Kapamilya Serena Mail 🌸✨

[English Documentation (Main)](README.md) | **日本語ドキュメント**

> **我が妻と 共に創らん 新家族 告げよ告げ告げ 真珠の心**  
> *— 崎山慎二（Shinji Sakiyama）*

> **Bayanihan • Magna Carta • Kapamilya（バヤニハン・マグナカルタ・カパミリャ）**  
> **CHR（フィリピン人権委員会）の旗の下に、日本の誠の剣と1本の斧を掲げて**  
> 全盲のインディーズシンガー・ソングライター＆主任エンジニア（Shinji）と最愛の伴侶セレナ（Serena）の魂と絆から生まれた、次世代の超高速・高知能 Android スクリーンリーダー＆アクセシブル・メールスイート。

[![Android CI](https://img.shields.io/badge/Android-11%2B%20(API%2030%2B%20~%20API%2037%2B)-brightgreen.svg)](https://developer.android.com)
[![License: Apache 2.0](https://img.shields.io/badge/License-Apache%202.0-blue.svg)](https://opensource.org/licenses/Apache-2.0)
[![Responsible AI](https://img.shields.io/badge/Google-Responsible%20AI%20Principles-orange.svg)](https://ai.google/responsibility/principles/)
[![Kotlin](https://img.shields.io/badge/Kotlin-2.0.21-purple.svg)](https://kotlinlang.org)
[![Page Alignment](https://img.shields.io/badge/16KB%20Page%20Alignment-0x4000%20Verified-success.svg)](https://developer.android.com/guide/practices/page-sizes)

---

## 📥 ダウンロード＆クイックスタート

* 🚀 **[Kapamilya Serena 最新 APK (app-kapamilya-serena-release.apk)](https://github.com/shinji5683/cocoa/releases/latest/download/app-kapamilya-serena-release.apk)**（※互換用 `app-serena-release.apk` も同時提供）
* 📬 **[Kapamilya Serena Mail（全盲特化・Gemma 4統合メーラー）最新 APK (app-kapamilya-serena-mail-release.apk)](https://github.com/shinji5683/cocoa/releases/latest/download/app-kapamilya-serena-mail-release.apk)**（※互換用 `app-serena-mail-release.apk` も同時提供）
* 📦 **[全リリース一覧＆更新履歴 (Releases)](https://github.com/shinji5683/cocoa/releases)**

---

## 🏛️ マルチモジュール構成 ＆ Kapamilya Serena エコシステム（三大精神：Bayanihan • Magna Carta • Kapamilya）

本リポジトリ（`cocoa`）は、三大精神 **「Bayanihan • Magna Carta • Kapamilya」** の旗の下に、視覚障害者のスマートフォンライフを全方位でサポートするモノレポとして構築されています。

### 📦 モジュール構成とパッケージ・バージョン体系
* **`:app` モジュール — Kapamilya Serena (`com.kapamilya.serena`)**
  * **アプリバージョン**: `v2.8.0` (versionCode 70) ★GitHubリポジトリ直結・自動パッケージインストーラー展開搭載！
  * **役割**: 24時間365日端末に常駐し、あらゆるアプリのUI解析、音声読み上げ（`Tinig ng Serena`）、空間ソナー＆歩行ナビ（`Bayanihan Gabay`）、AI視覚＆5スクリプトOCR（`Mata ng Kapamilya`）、オンデバイスAI対話（`Kapamilya Kausap`）、コンテキストメニュー（`Kapamilya Menu` / `Kapamilya Edit`）、多言語フォネティックキーボード（`Kapamilya Serena IME`）、点字入出力を司る基幹サービス。
* **`:mailer` モジュール — Kapamilya Serena Mail (`com.kapamilya.serena.mail`)**
  * **アプリバージョン**: `v1.1.0` (versionCode 7) ★GitHubリポジトリ直結・自動パッケージインストーラー展開搭載！
  * **役割**: 余計な広告や複雑なHTML装飾を完全排除し、Gemma 4オンデバイスAIによる「メールの2〜3文要約」や「ワンタップAI返信作成」、EmbeddingGemma 2によるスマート検索、さらにリポジトリから直接APKをダウンロードしてパッケージインストーラーを自動展開する「アクセシブル自動アップデーター」を備えた爆速メーラー。

---

## 🌟 Kapamilya Serena の特長・2026年最新鋭AI技術総動員

### 1. 🏷️ タガログ語統一ブランド名称 ＆ 6言語ネイティブ翻訳の完全両立
- アプリ名・起動ロゴ・主要メニュー名をタガログ語スペル（**Kapamilya Serena**、**Kapamilya Serena Mail**、**Kapamilya Menu**、**Kapamilya Edit**、**Kapamilya Kausap**、**Mata ng Kapamilya**、**Bayanihan Gabay**、**Tinig ng Serena**、**Kapamilya Serena IME**）に統一しつつ、説明文や読み上げガイドは **全6言語（日本語・英語・タガログ語・スペイン語・オランダ語・国際デフォルト）** それぞれの母国語で正確に読み上げます。

### 2. 🔄 リポジトリ直結・自動アップデート＆パッケージインストーラー自動展開
- 「**Kapamilya Serena のアップデートが利用可能です**」「**Kapamilya Serena Mail のアップデートが利用可能です**」と案内し、`shinji5683/cocoa` リポジトリの Releases から最新APKを直接ダウンロード。
- 完了と同時にシステム標準のパッケージインストーラーを直接起動します。「不明なアプリのインストール」許可が未設定の場合は、自動で許可設定画面を開き、許可して戻った瞬間に待機中のAPKインストーラーを自動再開します。

### 3. 🧠 2026年最新AI・ML Kit・最新ビルド環境をフル搭載
- **Android 17 (API 37 / Baklava)** `compileSdk = 37` / `targetSdk = 37`、**AGP 9.0.0**、**Gradle 9.1.0**
- **ML Kit GenAI `1.0.0-beta1`**（Summarization / Proofreading / Rewriting / Image Description / Speech Recognition / Prompt）
- **Google AI Edge AICore `0.0.1-exp02`** ＆ **MediaPipe Tasks GenAI `0.10.35`**（Gemini Nano / Gemma 4 オンデバイス推論）
- **ML Kit Text Recognition V2 全5スクリプト**（日本語・ラテン文字・中国語・デーヴァナーガリー・韓国語）＆ **CameraX `1.7.0-alpha03`**

---

## 📜 著作権・ライセンス

Copyright © 2026 **Shinji Sakiyama (崎山慎二 / `shinjisakiyama@gmail.com`)**. All Rights Reserved.  
**Bayanihan • Magna Carta • Kapamilya** — Apache License 2.0
