# Sahayogi Gemini Flash-Lite Proxy

Keeps `GEMINI_API_KEY` off the Android APK and enforces the strict Sahayogi Sathi intent JSON schema.

## Run locally

```bash
export GEMINI_API_KEY="your-key-here"
node server.mjs
```

Then point the Android app at it in `local.properties` (git-ignored):

```properties
sahayogi.aiProxyUrl=http://10.0.2.2:8787/v1/intent
```
