# Personal browser and assistant app

The APK includes a basic HTTPS browser with up to five tabs, URL/search entry,
back navigation, and reload. Websites and their sign-in pages run in Android
WebView; the app does not bypass site authentication or security checks.

The browser and offline AI controls use simple English plus short Bangla/Banglish
text. Technical labels remain clear and easy to recognize.

The AI button can open the Rails assistant when you provide the HTTPS base URL
of a server running the assistant feature, such as
`https://your-assistant.example`. That server must be deployed and configured
with Ollama or an OpenAI API key. This APK does not contain a model, provide an
AI service by itself, or offer unlimited cloud compute.

The Offline AI screen can load a compatible `.litertlm` chat model from the
phone. Choose the model file once; it is copied to the app cache and runs
locally. A small text model is recommended on phones with limited RAM. Download
models only from a model publisher or repository you trust, because model files
are executable native runtime inputs.

With an offline model ready, use **Summarize current page** or
**Translate page to Bangla** to send up to 12,000 characters of the open page
to the on-device model. Page text stays on the phone for these actions.

Opening an assistant server requires a confirmation dialog. The browser does
not change or deploy anything automatically, and it does not grant write access
to GitHub or any DevOps account.

The APK is built by the `Android assistant APK` GitHub Actions workflow. Its
APK artifact can be downloaded from the workflow run for seven days.

This personal build uses the Android package ID
`org.bestpractices.assistant.personal.v2`, separate from earlier preview
builds, so it can be installed alongside them without replacing or uninstalling
the old app.
