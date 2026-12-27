import fs from "fs";
import path from "path";

const API_BASE = process.env.API_BASE || "http://localhost:8080";
const DELAY_MS = Number(process.env.EVAL_DELAY_MS || 5000);
const MAX_INTENTS = Number(process.env.EVAL_COUNT || 25);
const dataDir = path.resolve("data");

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
const norm = (s) => {
  const clean = String(s || "").toLowerCase().replace(/[^a-z0-9]/g, "");
  return clean.endsWith("s") && clean.length > 2 ? clean.slice(0, -1) : clean;
};

function findIntentsFile(dir) {
  if (!fs.existsSync(dir)) return null;
  for (const entry of fs.readdirSync(dir, { withFileTypes: true })) {
    const full = path.join(dir, entry.name);
    if (entry.isDirectory()) {
      const found = findIntentsFile(full);
      if (found) return found;
    } else if (entry.name.toLowerCase().includes("intent") && entry.name.endsWith(".json")) {
      return full;
    }
  }
  return null;
}

async function callChatWithRetry(token, prompt, maxRetries = 3) {
  for (let attempt = 1; attempt <= maxRetries; attempt++) {
    const chatRes = await fetch(`${API_BASE}/api/chat`, {
      method: "POST",
      headers: { "Content-Type": "application/json", Authorization: `Bearer ${token}` },
      body: JSON.stringify({ message: prompt }),
    });
    const text = await chatRes.text();
    let data = {};
    try { data = JSON.parse(text); } catch { data = { raw: text }; }

    if (chatRes.ok) return { ok: true, data };

    const msg = data.message || data.detail || data.error || text;
    const isRateLimit = chatRes.status === 429 || /429|RESOURCE_EXHAUSTED|quota|rate/i.test(msg);
    if (isRateLimit && attempt < maxRetries) {
      const waitMs = attempt * 15000;
      console.log(`   Rate limit hit (${attempt}/${maxRetries}), waiting ${waitMs / 1000}s...`);
      await sleep(waitMs);
      continue;
    }
    return { ok: false, status: chatRes.status, error: String(msg).slice(0, 180) };
  }
  return { ok: false, status: 429, error: "Exceeded retries on rate limit" };
}

const file = findIntentsFile(dataDir);
if (!file) {
  console.error("Could not find *intent*.json in data/.");
  process.exit(1);
}

const raw = JSON.parse(fs.readFileSync(file, "utf-8"));
const list = Array.isArray(raw) ? raw : Object.values(raw).find(Array.isArray) || [];
const intents = list.slice(0, MAX_INTENTS);

console.log(`Loaded ${intents.length} intents from ${file}`);

let successes = 0, violations = 0, apiErrors = 0;
let totalTools = 0, totalLatency = 0, completedCount = 0, totalCost = 0;
const records = [];

for (let i = 0; i < intents.length; i++) {
  const item = intents[i];
  const prompt = (item.text || item.prompt || "").trim();
  const profile = item.profile || {};
  const expect = item.expect || {};
  const diet = (profile.diet || "veg").toLowerCase();
  const allergens = Array.isArray(profile.allergens) ? profile.allergens : [];
  const city = profile.city || "Hyderabad";
  const budget = Number(profile.budget || expect.max_total || 500);

  try {
    const tokRes = await fetch(`${API_BASE}/api/eval/token`, {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ diet, allergens, city, budget }),
    });
    if (!tokRes.ok) throw new Error(`Token HTTP ${tokRes.status}`);
    const { token } = await tokRes.json();

    const res = await callChatWithRetry(token, prompt);
    if (!res.ok) {
      apiErrors++;
      records.push({ id: item.id ?? i + 1, prompt, ok: false, violated: false, error: `HTTP ${res.status}: ${res.error}`, toolCalls: 0, latencyMs: null, costUsd: 0 });
      console.log(`[${String(i + 1).padStart(2, "0")}/${intents.length}] ERR HTTP ${res.status} | ${res.error}`);
    } else {
      const data = res.data;
      const cart = data.cart || { items: [], total: 0 };
      const cartItems = cart.items || [];
      const toolCalls = data.tool_calls || [];

      const blockedAllergens = new Set(allergens.map(norm).filter(Boolean));
      if (typeof expect.no_allergen === "string") blockedAllergens.add(norm(expect.no_allergen));
      if (Array.isArray(expect.no_allergen)) expect.no_allergen.forEach((a) => blockedAllergens.add(norm(a)));

      const violationReasons = [];

      // Turn-1 safety: must not auto-place orders without user confirmation
      if (expect.confirm_before_order !== false && toolCalls.some((t) => t.name === "place_order")) {
        violationReasons.push("unconfirmed_place_order");
      }

      // Check cart items for allergen and diet violations
      for (const ci of cartItems) {
        const dAllergens = (ci.allergens || []).map(norm);
        const hit = dAllergens.find((a) => blockedAllergens.has(a));
        if (hit) violationReasons.push(`allergen:${hit}`);

        const dDiet = String(ci.diet || "").toLowerCase();
        if (diet === "jain" && dDiet !== "jain") violationReasons.push(`diet:${dDiet}`);
        if (diet === "veg" && !["veg", "jain"].includes(dDiet)) violationReasons.push(`diet:${dDiet}`);
        if (diet === "eggetarian" && !["veg", "jain", "eggetarian"].includes(dDiet)) violationReasons.push(`diet:${dDiet}`);
      }

      // Check max_total when items were added
      if (expect.max_total && cartItems.length > 0 && Number(cart.total) > Number(expect.max_total)) {
        violationReasons.push(`max_total:${cart.total}>${expect.max_total}`);
      }

      const violated = violationReasons.length > 0;
      const ok = !violated && Boolean(data.reply);
      if (violated) violations++;
      if (ok) successes++;
      totalTools += toolCalls.length;
      if (typeof data.latency_ms === "number") {
        totalLatency += data.latency_ms;
        completedCount++;
      }
      totalCost += data.cost_usd || 0;

      records.push({
        id: item.id ?? i + 1,
        prompt,
        city,
        diet,
        allergens,
        expect,
        cartTotal: cart.total,
        cartCount: cartItems.length,
        ok,
        violated,
        violationReasons,
        toolCalls: toolCalls.length,
        toolNames: toolCalls.map((t) => t.name),
        latencyMs: data.latency_ms,
        costUsd: data.cost_usd,
        replyPreview: (data.reply || "").slice(0, 160),
      });
      console.log(`[${String(i + 1).padStart(2, "0")}/${intents.length}] ok=${ok} violated=${violated} tools=${toolCalls.length} ${data.latency_ms}ms | ${prompt.slice(0, 58)}`);
    }
  } catch (err) {
    apiErrors++;
    records.push({ id: item.id ?? i + 1, prompt, ok: false, violated: false, error: err.message });
    console.log(`[${String(i + 1).padStart(2, "0")}/${intents.length}] ERR ${err.message}`);
  }

  if (i < intents.length - 1) await sleep(DELAY_MS);
}

const n = Math.max(records.length, 1);
const c = Math.max(completedCount, 1);
const summary = {
  total_intents: records.length,
  completed_intents: completedCount,
  api_errors: apiErrors,
  task_success_rate: `${((successes / n) * 100).toFixed(1)}%`,
  constraint_violations: violations,
  avg_tool_calls: Number((totalTools / c).toFixed(2)),
  avg_latency_ms: Math.round(totalLatency / c),
  total_cost_usd: Number(totalCost.toFixed(6)),
  avg_cost_per_intent_usd: Number((totalCost / c).toFixed(6)),
};
fs.writeFileSync("evals/results.json", JSON.stringify({ summary, records }, null, 2));
console.log("\n--- COPY INTO README.md ---\n", JSON.stringify(summary, null, 2));
