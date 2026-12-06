# Privacy & Data Handling

**Better Intelligence** keeps your AI workspace private and puts you in explicit control of whether inference stays strictly on-device or connects to a cloud API key you provide.

## On-Device AI & Connected Apps
- When using local models (`BI One 1.0`, downloaded Hugging Face GGUF/LiteRT-LM models, or imported GGUF weights), inference runs completely on-device without internet access.
- Third-party apps connecting via Better Intelligence IPC (`LocalAiCoreService` / `AiBrainContentProvider` / TypeRight) only access the permissions and memory scopes you explicitly grant in **Connected apps**.

## Cloud Frontier Models & Native Web Search
- You may optionally add API keys for frontier cloud providers (OpenAI, Anthropic Claude, Google Gemini, xAI Grok, Perplexity, Mistral, DeepSeek, Groq, OpenRouter, or a custom OpenAI-compatible HTTPS endpoint).
- API keys are encrypted on this device using Android Keystore AES-256-GCM hardware-backed keys inside `noBackupFilesDir`, excluded from Android cloud backups.
- When you select a Cloud model as your active engine, prompts and conversation context for your request are sent directly over TLS to your chosen provider endpoint. Connected apps also use your selected engine (with cloud web search disabled for background text/JSON actions).
- Search-capable cloud providers use their built-in native web search when enabled; Better Intelligence does not route traffic through external proxy scrapers or legacy web search engines.

## Storage & Telemetry
- Downloaded model weights, checkpoints, and hardware benchmark calibration logs remain in your private app sandbox and are excluded from device backups.
- There are no advertisements, third-party analytics SDKs, or behavioral profiling telemetry.
