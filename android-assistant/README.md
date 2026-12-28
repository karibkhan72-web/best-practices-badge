# Personal browser and assistant app

The APK includes a basic HTTPS browser with up to five tabs, URL/search entry,
back navigation, and reload. Websites and their sign-in pages run in Android
WebView; the app does not bypass site authentication or security checks.

The AI button can open the Rails assistant when you provide the HTTPS base URL
of a server running the assistant feature, such as
`https://your-assistant.example`. That server must be deployed and configured
with Ollama or an OpenAI API key. This APK does not contain a model, provide an
AI service by itself, or offer unlimited cloud compute.

Opening an assistant server requires a confirmation dialog. The browser does
not change or deploy anything automatically, and it does not grant write access
to GitHub or any DevOps account.

The APK is built by the `Android assistant APK` GitHub Actions workflow. Its
APK artifact can be downloaded from the workflow run for seven days.
