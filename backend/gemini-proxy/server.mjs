import http from "node:http";

const PORT = Number(process.env.PORT || 8787);
const GEMINI_API_KEY = process.env.GEMINI_API_KEY || "";
const GEMINI_MODEL = process.env.GEMINI_MODEL || "gemini-flash-lite-latest";

const RESPONSE_SCHEMA = {
  type: "OBJECT",
  properties: {
    intent: {
      type: "STRING",
      enum: [
        "OPEN_APP",
        "MAKE_CALL",
        "GO_BACK",
        "GO_HOME",
        "SCROLL",
        "TAP_ELEMENT",
        "READ_SCREEN",
        "FIND_ELEMENT",
        "TYPE_TEXT",
        "UNKNOWN",
      ],
    },
    target: { type: "STRING", nullable: true },
    secondary_target: { type: "STRING", nullable: true },
    direction: { type: "STRING", enum: ["UP", "DOWN", "LEFT", "RIGHT"], nullable: true },
    text_to_type: { type: "STRING", nullable: true },
    confidence: { type: "NUMBER" },
    nepali_prompt: { type: "STRING" },
    clarification_question: { type: "STRING", nullable: true },
  },
  required: ["intent", "confidence", "nepali_prompt"],
};

const SYSTEM_PROMPT = `You are the NLU classifier for Sahayogi Sathi, a Nepali smartphone teaching assistant for elderly users.
Convert the user's Nepali (Devanagari or Romanized) utterance into ONE intent from the strict JSON schema.
Never invent unsupported intents. For payments, banking, OTP, PIN, passwords, or deletions, return intent="UNKNOWN" with confidence=0.0.
Keep nepali_prompt very short, polite, and in simple Nepali.`;

const server = http.createServer(async (req, res) => {
  if (req.method === "GET" && req.url === "/health") {
    res.writeHead(200, { "Content-Type": "application/json" });
    res.end(JSON.stringify({ ok: true, model: GEMINI_MODEL }));
    return;
  }

  if (req.method !== "POST" || req.url !== "/v1/intent") {
    res.writeHead(404, { "Content-Type": "application/json" });
    res.end(JSON.stringify({ error: "Not found" }));
    return;
  }

  if (!GEMINI_API_KEY) {
    res.writeHead(503, { "Content-Type": "application/json" });
    res.end(JSON.stringify({ error: "GEMINI_API_KEY is not configured on proxy" }));
    return;
  }

  let body = "";
  for await (const chunk of req) {
    body += chunk;
    if (body.length > 16_384) {
      res.writeHead(413);
      res.end();
      return;
    }
  }

  try {
    const { utterance = "", foregroundApp = "", visibleLabels = [] } = JSON.parse(body || "{}");
    const prompt = `User said: "${String(utterance).slice(0, 200)}"\nForeground app: ${foregroundApp}\nVisible labels: ${visibleLabels.slice(0, 10).join(", ")}`;

    const endpoint = `https://generativelanguage.googleapis.com/v1beta/models/${encodeURIComponent(GEMINI_MODEL)}:generateContent?key=${encodeURIComponent(GEMINI_API_KEY)}`;
    const upstream = await fetch(endpoint, {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({
        systemInstruction: { parts: [{ text: SYSTEM_PROMPT }] },
        contents: [{ role: "user", parts: [{ text: prompt }] }],
        generationConfig: {
          temperature: 0.1,
          responseMimeType: "application/json",
          responseSchema: RESPONSE_SCHEMA,
        },
      }),
    });

    if (upstream.status === 429) {
      res.writeHead(429, { "Content-Type": "application/json" });
      res.end(JSON.stringify({ error: "Quota exhausted" }));
      return;
    }
    if (!upstream.ok) {
      res.writeHead(502, { "Content-Type": "application/json" });
      res.end(JSON.stringify({ error: `Upstream HTTP ${upstream.status}` }));
      return;
    }

    const data = await upstream.json();
    const text = data?.candidates?.[0]?.content?.parts?.[0]?.text;
    if (!text) {
      res.writeHead(502, { "Content-Type": "application/json" });
      res.end(JSON.stringify({ error: "Empty model response" }));
      return;
    }

    res.writeHead(200, { "Content-Type": "application/json" });
    res.end(text);
  } catch (err) {
    res.writeHead(500, { "Content-Type": "application/json" });
    res.end(JSON.stringify({ error: "Proxy error" }));
  }
});

server.listen(PORT, () => {
  console.log(`Sahayogi Gemini proxy listening on :${PORT} (model=${GEMINI_MODEL})`);
});
