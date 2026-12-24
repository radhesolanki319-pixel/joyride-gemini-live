# Joyride Live (Variant B)

Joyride ka Gemini Live wala alag app. Package: `inc.fun.joyride.geminilive`
(purane Joyride ke saath reh sakta hai). OpenAI/ChatGPT/Skydive pura hataya gaya.

## Kaise chalta hai
- Dimag: **Gemini Live API** official raw WebSocket
  (`wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent`).
  "Antigravity SDK" naam ka koi public Android SDK uplabdh nahi hai — yahi asal raasta hai.
- Model pehle `gemini-4-live`, na chale toh khud `gemini-3.1-flash-live-preview`,
  fir `gemini-2.5-flash-native-audio-latest` try hota hai. Settings me model badal sakte ho.
  (Purane `gemini-live-2.5-flash-preview` / `gemini-2.0-flash-live-001` band ho chuke hain.)
- Mic awaaz 16kHz PCM + screen JPEG frames (MediaProjection) session ko jaate hain.
- Model ki awaaz 24kHz PCM speaker par bajti hai.
- Model ke `phone_action` function call (tap/swipe/type/back/home/scroll/done,
  coordinates 0-1000) Accessibility service se chalte hain. Overlay pill haal dikhata hai.
- Live atke toh text fallback: kaam likho, `generateContent` + screenshot + action JSON
  loop (10 kadam tak) wahi kaam karta hai.

## API key
Key app ke andar khud daalni hai. Key AndroidKeyStore (AES-GCM) se band karke
sirf phone me rehti hai — APK/repo/chat me kabhi nahi. Key na ho toh app saaf bolta hai.

## Seema
Password/OTP/paisa wala kadam app nahi karta. Screen aur mic sirf session ke
dauraan Gemini ko jaate hain; notification par Stop hai.

## Build
GitHub Actions (`workflow_dispatch` / push) release APK sign karke artifact deta hai.
Signing keystore repo me nahi hai; base64 + password GitHub secrets se aate hain.

Original Joyride: fundotinc/joyride (MIT) — LICENSE saath hai.
