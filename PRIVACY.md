# Better Intelligence privacy policy

Developer: HaveAnIdea. Contact: siddharthpazhoor@gmail.com. Android package: com.aistudio.betterintelligence.mobile.
Public policy: https://haveanidea.co/better-intelligence/privacy/

## Local models and connected apps

On-device AI uses downloaded or imported models and does not send inference requests to cloud providers by default. Connected-app requests, selected-text polishing, and any permitted memory used by connected apps are processed on-device, even if cloud chat is active in Better Intelligence. If you configure a cloud API key and explicitly assign that cloud model to a specific connected app (after reviewing its destination notice), requests from that app use the assigned cloud provider while unassigned apps remain on-device. Connected apps use Android identity checks and your explicit grants, which you can revoke at any time; deleting an API key, changing its endpoint, or revoking an app reverts it to local models. Connected apps cannot read your Better Intelligence chat history or attachments. Their own privacy policies apply to what they do with results.

Chats, drafts, local memory, settings, and grants are stored in private app storage. Delete chats from the conversation drawer and manage memory or revoke grants in Settings. Model files and credentials are excluded from Android backup. Android's backup settings apply to other eligible app data.

## Optional cloud chat

Better Intelligence defaults to local inference. Saving an API key does not enable cloud chat. When you review the destination and enable cloud chat, the selected provider or custom HTTPS endpoint receives your message, recent turns from the same conversation, any document excerpts or supported images you attach, and your API key for authentication. Saved memory notes are not automatically sent. Cloud chat remains active until you switch back to local. Changing the destination requires you to confirm it again.

Native cloud web search is off by default. When you enable it for a supported provider, the provider may share related text with its search partners. Provider terms govern how these services use or retain data, and your provider may charge your API account. HaveAnIdea does not route cloud chat through its own proxy. Keys are encrypted using Android Keystore and kept in no-backup storage. Removing a key removes it from this app, not from the provider or prior requests.

Testing an API connection sends a fixed test prompt, model ID, and API key to the selected destination, not your chat. Fetching available models sends an authenticated model-list request.

## Downloads, links and support

Model downloads and discovery connect to Hugging Face, model publishers, or their download hosts. These services receive the selected search or download request and ordinary connection information such as your IP address. Opening a link contacts the site you open. Choosing Report response opens a Google form; the app does not attach your chat. Google receives what you choose to submit. Contact the developer at the address above for privacy or deletion questions.
