# Better Intelligence assistant

The application opens in chat. The drawer contains conversation search, saved chats, Models, Connected apps and Settings. Downloaded models and application permissions stay in the existing BI storage. An installed text model is selected automatically unless a specific assignment is configured. Calculations and device-clock questions can run without a model.

## Runtime boundaries

| Responsibility | Implementation |
| --- | --- |
| Chat, streaming and drafts | `chat/ChatViewModel`, `ui/screens/ChatScreen`, Room conversation and message rows |
| Model choice and native inference | `chat/ChatInference`, `AiCoreRepository`, `engine/InferenceEngine`, llama.cpp and LiteRT-LM |
| Shared model ownership | `ipc/ClientRequests`, used by chat, Binder, ContentProvider and the capability task router |
| Public research | `chat/ChatResearch`, `AnswerRoutingPolicy`, `ResearchPlanner`, `DiscoveryChain` and `PublicWebResearch` |
| Reading and verification | `ResearchRobots`, `WebPageExtractor`, `EventEvidence`, `EvidenceRanking`, `EvidencePacket` and `ClaimVerification` |
| Media and documents | shared LiteRT media admission, Android on-device speech recognition and voices, bounded document reader |
| Files and background transfers | Android file picker, existing model downloads and WorkManager |

The Neuron review covered its chat composer, history, search stages, continuation, media routing, provider adapters and actual conversation export. BI retains its existing database, evidence rules, native admission and IPC identity. Chat uses direct calls on the shared scheduler. It does not need Neuron, a Binder connection or another activity to generate a reply. Research completes outside the model lease, so external polishing can run while chat retrieves sources. A model load, stream or task stays under one lease until its native work has finished.

## Research modes

- **Auto** uses public evidence for requests that need it and may recover when the local answer cannot help. Calculations, ordinary writing and translation stay local. Public follow-ups use bounded subject context from the active chat.
- **Local only** disables retrieval for the conversation. BI needs separate permission before using any provider. Files are processed locally in every mode.
- **Web search** performs a targeted lookup. Retrieved publisher passages are checked against the question. Search snippets are discovery leads.
- **Deep research** uses the same passage and claim checks with a larger bounded query budget and a second discovery provider when configured. The planner checks coverage for separate subject facets. Stop cancels the active stage. Already completed source-backed results remain available in history.

The reader uses a shared request quota, public-address DNS, HTTPS, redirect guards and publisher rules. It extracts static article content, tables, metadata and JSON-LD event records. Publisher passages are treated as data. When a draft makes unsupported claims, BI can retain extractive findings or show an incomplete evidence report. No model-supplied URL is used as a citation target. A response is rendered after verification for researched questions, while local generation streams on screen.

Exa and the bounded BI source directory are available by default after consent. Users can enable Wikipedia or Mwmbl, configure a private SearXNG instance with JSON output enabled, or store their own Brave Search key in Android Keystore-backed storage. Brave keys are sent only to Brave and are never forwarded on redirects. Mwmbl’s advertised anonymous access has IP-based limits. DuckDuckGo Instant Answer is unsuitable for general discovery. Wikidata is a useful future structured adapter where entity linking and freshness can be measured. The default reader does not execute site scripts. Sites requiring scripts, an account or consent challenges may need another accessible source.

Provider references are the [Exa MCP docs](https://exa.ai/docs/get-started/exa-mcp), [SearXNG Search API](https://docs.searxng.org/dev/search_api.html), [Brave authentication](https://api-dashboard.search.brave.com/documentation/guides/authentication), [Mwmbl developer access](https://developer.mwmbl.org/) and [Wikimedia API access policies](https://www.mediawiki.org/wiki/Wikimedia_APIs/Access_policy).

## Migration and privacy

Room migration 11 → 12 adds saved chats, imported conversation keys, per-memory app grants and a signer identity for client policies. Existing rows remain in place. Older client grants are associated with the installed signer on their first return. Subsequent signer changes require new approval. An installed app with memory permission can read its own active notes, individually shared notes and older local notes covered by an explicit legacy category selection.

In Neuron, open **History**, choose a conversation and select **Export conversation**. In BI, open **Settings → Import conversations** and paste the exported JSON or pick a JSON file. Existing Neuron exports contain message text and citations, so media attachments and drafts do not transfer. BI imports valid HTTPS citation targets and labels their provenance. Importing the same Neuron conversation twice skips the duplicate. The original Neuron history stays in Neuron.

Files accepted by chat include JPEG, PNG, WebP, UTF-8 text, Markdown, CSV and searchable PDFs on Android 15 or later. Image analysis requires an installed vision model and sufficient headroom. PDF extraction reads at most 30 pages and selects excerpts that fit the model context. Dictation requires Android's on-device recognizer. Read aloud requires an installed offline voice. Document and image bytes are not kept as durable chat attachments. The stored messages contain the attachment label and answer text.

## Reproducing checks

Run `:app:testDebugUnitTest :app:assembleDebug :app:assembleDebugAndroidTest :app:lintDebug` using the pinned Android SDK and Rust toolchain. Add `-PbiValidationPackage=true -PbiIpcValidation=true` with the sample client tasks to use isolated validation packages. Stage the checksum-verified SmolLM2 360M GGUF in the validation installation and use `ChatWorkflowDeviceTest` with `assistantWorkflow=true`. Use `ServiceIntegrationSetupTest` with `fixtureModel=smol` and `approveSample=true` before `RustServiceCompatibilityTest`. The latter holds a stream open and sends an overlapping polish request from a different Android UID than BI.

`AssistantResearchDeviceTest` accepts `assistantLiveWeb=true` and runs fixed public lookups using deterministic synthesis. The JVM opt-in `LiveWebReliabilityBenchmarkTest` also compares the frozen v27 reader. The device suite records discovery/extraction outcomes, eligible citations and duration. This measures live retrieval and extractive synthesis, independently of native model quality. Actual hardware throughput depends on the model, device and runtime.

The answer menu opens BI's public Google response report form inside the app. Other distributors can configure their own final HTTPS form URL with `-PbiReportFormUrl=<public HTTPS form URL>`. Verify on a clean install that the form opens and can deliver a report without requiring sign-in. BI sends no chat text to the form automatically.

The shared runtime and compiled-cache policy are described in [Adaptive memory](ADAPTIVE_MEMORY.md).
## Planner in 3.1.20

Open **Settings → Assigned models** and pick a text model in the top card. Assign specialists as needed. In chat, tap the model name under the input and choose **Planner**. Choosing a local or cloud model there returns to direct chat. The on-device defaults page retains the existing local routing, fallback and processor settings. These preferences and the connected-app API are independent of Planner.

The coordinator can handle text itself or select up to two ordered steps per turn. BI checks its proposed role names against the selected models and the attachment type. Only the final result streams into the assistant message. A second worker receives the first result as quoted data. Unrecognised plans fall back to the coordinator for text or the required attachment handler for media. The planner sees a short request excerpt for routing. It does not receive the attachment bytes during routing.

- Local choices use installed weights and the existing runtime capability checks. Cloud choices use configured providers and their selected or discovered models. Support checks are conservative for unfamiliar media models. Model access still depends on the account and provider.
- Image analysis accepts PNG, JPEG or WebP. Audio accepts mono 16-bit 16 kHz PCM WAV of up to 12 seconds. Video understanding uses Gemini and accepts MP4 up to 6 MB.
- For text-to-image or text-to-video, configure Grok, then tap **Check Grok models** in the relevant card. Only account-listed Imagine models are offered. Results use temporary provider links. Save the result promptly.
- Choose **Always allow** when assigning a cloud model to a task. BI stores approval locally for that role, provider, endpoint and model. Earlier assignments ask once on first use or when reselected. Cancel leaves the previous assignment unchanged. Changing or removing the assignment revokes approval. Creating an image or video still requires confirmation for each job and may incur charges. Stopping a request cannot guarantee cancellation of an already submitted provider job.
- Removing or replacing an API key or changing endpoints invalidates the associated Planner bindings. This feature grants no new cloud or memory permissions to other apps.
