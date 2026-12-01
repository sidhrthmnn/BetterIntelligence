# Better Intelligence privacy policy

Updated 1 December 2026 for the integrated assistant.

Developer is HaveAnIdea. Contact siddharthpazhoor@gmail.com. Android package is `com.aistudio.betterintelligence.mobile`.

## Local AI and your data

Chat, documents, media analysis and connected-app inference run on your Android device using downloaded models. There is no cloud language-model fallback. Conversations, drafts, source excerpts, access grants and notes are stored in BI's private Android storage. You can delete a conversation from the drawer, manage notes in Settings → Memory and revoke app access under Connected apps. Android backup follows the device's settings. Model files and temporary research data are excluded.

Files picked for a chat are read locally. Chat stores the attachment label and answer, with document or image bytes held temporarily for analysis. Local dictation uses Android's on-device speech recognition and requests microphone permission only when you use it. Read aloud uses an installed offline Android voice. The chat-history import reads only Neuron JSON that you choose or paste. It does not open Neuron's private files.

Choosing Report response opens the developer's Google Form over HTTPS. You can submit without signing in. BI does not attach your chat. Google Forms receives the details you enter and submit so the developer can review your report.

## Optional public web research

BI needs your permission to search. It sends public query terms and standard connection information, including your IP address, to Exa or the providers you explicitly configure. These may include Wikipedia, Mwmbl, a SearXNG instance you choose and Brave Search. BI stores a Brave token in Android Keystore-backed encrypted storage and sends it only to Brave. Public websites requested directly or found through BI's source directory receive their requested URL and standard connection information. Publisher and provider privacy policies apply.

Auto uses retrieval when a question needs current or external evidence. Use Local only in the composer to keep a conversation offline. BI does not send whole conversations, memory notes, files, microphone recordings or connected-app requests to search providers. Some secret and personal-data patterns block search, but they cannot identify every kind of sensitive information. Keep private details out of public searches. Optional source images are loaded when you choose to show them.

Source text is extracted and checked on the device. Temporary search data can be cleared in Settings → Web search. A bounded local diagnostic cache records categorical outcomes and counts for search and verification and excludes prompt and answer bodies. BI does not send this diagnostic cache to the developer.

An internet connection is also used to discover and download models from Hugging Face and model publishers. Those services receive the selected model URL and connection data.

## Connected applications

Other apps can use BI only with Android identity checks and your approval. Grants apply to specific operations. Connected apps cannot read your conversation history or chat attachments through BI. Memory permission is separate. Connected apps can read their own notes, memories you individually share, and applicable older notes from explicitly selected legacy categories. App request logs store operational metadata such as caller, task type, status and latency without storing input or output text. The connected app's own policy controls what it does with results.

For privacy and deletion questions, email siddharthpazhoor@gmail.com. Hardware benchmarks and inference diagnostics are processed locally.
