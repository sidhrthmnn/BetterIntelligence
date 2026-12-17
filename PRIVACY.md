# Better Intelligence privacy policy

Developer: HaveAnIdea. Contact: siddharthpazhoor@gmail.com. Android package: com.aistudio.betterintelligence.mobile.
Public policy: https://haveanidea.co/better-intelligence/privacy/

## Local models and connected apps

On-device AI uses downloaded or imported models and does not send inference requests to cloud providers by default. Connected apps use local models by default, even if cloud chat is active. You can approve a cloud provider as the primary or backup text model for an individual app. A backup can receive the original request, including permitted app context, when the primary fails before returning output. BI does not add saved memory notes to cloud requests. Remove the assignment, revoke app access or delete the provider key to stop future use. Connected apps cannot read your Better Intelligence chat history or attachments. Their own privacy policies apply to what they do with results.

Chats, drafts, local memory, settings, and grants are stored in private app storage. Delete chats from the conversation drawer and manage memory or revoke grants in Settings. BI opts out of Android backup and excludes app data from cloud backup and device transfer. Use Import & export to move conversations manually. Keep exported files private.

## Optional cloud chat

Better Intelligence defaults to local inference. Saving an API key does not enable cloud chat. When you review the destination and enable cloud chat, the selected provider or custom HTTPS endpoint receives your message, recent turns from the same conversation, any document excerpts or supported images you attach, and your API key for authentication. Saved memory notes are not automatically sent. Cloud chat remains active until you switch back to local. Changing the destination requires you to confirm it again.

In Planner, choosing **Always allow** authorizes the selected cloud model for that task across chats. The provider may receive your request, recent conversation, relevant attachments and earlier task results. BI stores this approval on your device. Change or remove the task in Settings → Assigned models to revoke it. Image and video generation still require confirmation for each job. Planner approvals do not grant access to connected apps.

Native cloud web search is off by default. When you enable it for a supported provider, the provider may share related text with its search partners. Provider terms govern how these services use or retain data, and your provider may charge your API account. HaveAnIdea does not route cloud chat through its own proxy. Keys are encrypted using Android Keystore and kept in no-backup storage. Removing a key removes it from this app, not from the provider or prior requests.

Testing an API connection sends a fixed test prompt, model ID, and API key to the selected destination, not your chat. Fetching available models sends an authenticated model-list request.

## Downloads, links and support

Model downloads and discovery connect to Hugging Face, model publishers, or their download hosts. These services receive the selected search or download request and ordinary connection information such as your IP address. Opening a link contacts the site you open. Choosing Report response opens a Google form; the app does not attach your chat. Google receives what you choose to submit. Contact the developer at the address above for privacy or deletion questions.
