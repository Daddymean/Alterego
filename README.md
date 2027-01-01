# Mirror Persona

> **An offline-first, private AI companion & cognitive second persona for shadow work, self-reflection, and decision mastery.**

Built with modern Android, Jetpack Compose, Material Design 3, local Room persistence, and Google DeepMind's Gemini API (`gemini-3.1-pro-preview`).

---

## Overview

**Mirror Persona** emulates your thinking, challenges self-deceptions, and reveals recurring cognitive blind spots. Rather than acting as a generic agreeable chatbot, the app introduces **"Grim"**—a stoic, sarcastic, and self-deprecating shadow guide who evolves across four stages as you reflect, journal, and confront tough decisions.

---

## Core Capabilities

### 1. Gemini Reflective Journal Analysis (`gemini-3.1-pro-preview`)
- **Corpus & Multi-Entry Synthesis**: Synthesizes longitudinal reflection entries to identify recurring patterns, core drivers, and emotional trajectories.
- **Deep Cognitive Insights**: Highlights psychological breakthroughs, detected biases, and actionable decision heuristics.
- **Dialectic Inquiries**: Generates challenging questions with one-tap shortcuts to spar directly with Grim in the Persona Chat.
- **Flexible Scope**: Supports analyzing all saved reflections, recent entries, custom multi-selected cohorts, or deep-diving into a single journal record.
- **Room Database Integration**: Insights can be saved to local history, rewarding growth XP and tracking personal evolution.

### 2. Shadow Persona ("Grim") Evolution Engine
- **Stage 1 — The Skeptic**: Aloof, observing, and mildly dismissive of surface rationalizations.
- **Stage 2 — The Provocateur**: Unpacks cognitive distortions with dry, sarcastic wit and stoic reality checks.
- **Stage 3 — The Dialectic Mirror**: Directly contrasts what you say with how you act; dismantles ego shields.
- **Stage 4 — The Integrated Shadow**: An uncompromising strategic ally grounded in radical self-honesty.

### 3. Dynamic Prompt Forge Hub
- Real-time prompt generation tailored to depth tiers (Surface, Deep, Dialectic Shadow) and focus lenses.
- Instant dialectic reframing of prompts through alternative philosophical angles.
- Convert prompts into actionable growth strategies.

### 4. Decision Simulator & Arena
- Simulate branching outcomes for high-stakes choices.
- Stress-test decisions against Grim's devil's advocate critiques and prediction rationales.

### 5. Private & Offline-First
- Local data persistence with Android Room Database (`JournalEntry`, `PersonaState`, `PersonaInsightEntity`, `GrowthStrategy`, `DecisionSimulation`).
- Local capture does not automatically upload journals to Firestore; explicit backup remains available. AI-assisted processing can still send content to configured cloud AI services.
- Development API keys are injected via `BuildConfig.GEMINI_API_KEY`; they are extractable from APKs. Do not distribute builds containing privileged keys.

---

## Architecture & Tech Stack

- **UI Framework**: Jetpack Compose with Material Design 3 (M3) dynamic theming.
- **Architecture**: MVVM with unidirectional data flow (Kotlin Coroutines, `StateFlow`, `SharingStarted.WhileSubscribed`).
- **Persistence**: Room Database with SQLite. Database-level encryption is not implemented. Android automatic backup is disabled; explicit Firebase backup remains available. Missing migration paths fail closed rather than wiping data.
- **Networking & AI**: Retrofit, OkHttp (60s timeout, exponential backoff), and Google Gemini REST API (`gemini-3.1-pro-preview`).
- **Audio / Speech**: Android Text-to-Speech (`TtsManager`) for auditory playback of reflections and insights.
- **Testing**: Robolectric local JVM testing and Roborazzi screenshot regression verification.

---

## Setup & Configuration

1. **Prerequisites**:
   - Android Studio Hedgehog (2023.1.1) or newer.
   - Android SDK 36 with minor API level 1 (compileSdk 36.1, minSdk 24).
   - JDK 17 or newer.

2. **Gemini API Key**:
   - Add your Gemini API key in the Secrets panel in AI Studio or via `.env`:
     ```env
     GEMINI_API_KEY="your-gemini-api-key-here"
     ```
   - Build with Gradle:
     ```bash
     ./gradlew assembleDebug
     ```

3. **Running Tests**:
   ```bash
   ./gradlew testDebugUnitTest
   ```

---

## License

Licensed under [Apache-2.0](LICENSE), except for third-party and separately marked components described in [NOTICE](NOTICE). Built with Google AI Studio.
