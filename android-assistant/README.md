# Android assistant app

This lightweight APK opens the Rails assistant in an Android WebView. The AI
model and API credentials stay on the server; the phone only displays the
conversation and sends chat requests over HTTPS.

Enter the HTTPS base URL for a server running the assistant feature, such as
`https://your-assistant.example`. The server must have the assistant PR
deployed and configured with either Ollama or an OpenAI API key. The APK does
not include an AI model and does not run Ollama on the phone.

The APK is built by the `Android assistant APK` GitHub Actions workflow. Its
debug APK artifact can be downloaded from the workflow run for seven days.
