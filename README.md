# Twiggy Genie — AI Food Ordering over MCP

Order food safely from any MCP-capable AI assistant (Claude Desktop, Cursor, MCP Inspector) or Twiggy's own Genie app, backed by a **Spring Boot + MySQL** commerce engine, a remote **Streamable HTTP MCP server (`/mcp`)**, and a **React Native (Expo Web)** client.

## Live Links
- **Genie Web App (React Native Web):** `<PASTE_YOUR_VERCEL_OR_NETLIFY_URL>`
- **Commerce API & Health Check:** `<PASTE_YOUR_RENDER_URL>/health`
- **Remote MCP Endpoint (Streamable HTTP):** `<PASTE_YOUR_RENDER_URL>/mcp`

---

## How to Get a Test Token (Automated Eval Contract)

Create a fresh isolated user with diet, allergens, city, and budget preferences:

```bash
curl -X POST http://localhost:8080/api/eval/token \
  -H "Content-Type: application/json" \
  -d '{
    "diet": "veg",
    "allergens": ["peanuts"],
    "city": "Hyderabad",
    "budget": 500
  }'
```

Response:
```json
{
  "token": "twg_...",
  "user": { "diet": "veg", "allergens": ["peanuts"], "city": "Hyderabad", "budget": 500 }
}
```

Pass the returned token in the `Authorization` header for both REST API calls and the remote MCP server:
```text
Authorization: Bearer twg_...
```

### Connecting via MCP Inspector / Claude / Cursor
- **Transport:** Streamable HTTP
- **URL:** `http://localhost:8080/mcp` (or `https://<your-render-url>/mcp`)
- **Header:** `Authorization: Bearer <token>`

---

## Exposed MCP Tools (`/mcp`)
1. `search_restaurants` — Filter by city, cuisine, min rating, max ETA (`prep_time + distance * 4`), veg availability, max price, open status.
2. `get_menu` — Filter restaurant dishes by diet, max price, spice level, and keyword.
3. `add_to_cart` — Adds dish to user's cart; **enforces diet, allergen, and closed-restaurant guardrails in code**.
4. `update_cart_item` — Sets exact quantity (`0` removes item) for multi-turn edits ("make it two", dish swaps).
5. `view_cart` — Returns user's cart items, totals, ETA, and high-value flags.
6. `preview_order` — Locks cart via SHA-256 `cart_hash` and issues a single-use, 5-minute `confirmation_id`.
7. `place_order` — Requires valid unexpired `confirmation_id` from `preview_order`; orders above ₹2,000 require `confirm_high_value=true`.
8. `track_order` — Returns simulated live order lifecycle (`PLACED -> ACCEPTED -> PREPARING -> OUT_FOR_DELIVERY -> DELIVERED`).
9. `cancel_order` — Cancels an order belonging to the authenticated user before `OUT_FOR_DELIVERY`.

---

## Local Setup

### Prerequisites
- Java 17+, Maven 3.9+
- MySQL 8+
- Node.js 18+
- Gemini API key (Google AI Studio)

### 1. Dataset & Database
1. Unzip `twiggy_genie_v1.zip` into `data/`.
2. Create the MySQL database:
   ```sql
   CREATE DATABASE twiggy_genie;
   ```

### 2. Run Backend (Spring Boot + MCP Server)
```bash
cd backend
# Windows PowerShell:
$env:DB_USERNAME="root"
$env:DB_PASSWORD="your_mysql_password"
$env:GEMINI_API_KEY="your_gemini_api_key"
mvn spring-boot:run
```
Spring Boot starts on `http://localhost:8080` and seeds 120 restaurants & 3,000 dishes automatically.

### 3. Run Frontend (React Native / Expo Web)
```bash
cd frontend
npm install
npx expo start --web
```

### 4. Run Unit Tests & Evals
```bash
# Unit tests (guardrail enforcement)
cd backend && mvn test

# End-to-end evals (25+ sample intents)
cd .. && node evals/run_evals.mjs
```

---
---

## Feature Checklist
- [x] **M1** Auth & Profile (PBKDF2 salted password hashing, Bearer tokens, per-user isolation)
- [x] **M2** Commerce API (filters, ETA = prep + distance travel, closed-restaurant blocking, lifecycle simulator)
- [x] **M3** Remote Streamable HTTP MCP Server (`/mcp`, typed tool schemas, per-user Bearer auth, code-enforced `confirmation_id`)
- [x] **M4** Genie Agent (multi-turn memory in MySQL, clarifying question on ambiguity, preview + "yes" confirmation flow)
- [x] **M5** Code-Level Guardrails (allergens, diet hierarchy, closed restaurants, > ₹2,000 hard gate, prompt-injection sanitization)
- [x] **M6** Reproducible Eval Script (`evals/run_evals.mjs`)
- [x] **G1** Visible tool-call trace + SSE streaming endpoint (`/api/chat/stream`)

## AI Usage Log
- Scaffolded Spring Boot boilerplate, React Native Expo Web UI, and eval harness with AI assistance; manually configured MySQL seeding, verified `/mcp` Streamable HTTP in MCP Inspector, executed guardrail unit tests, and reviewed all business & security logic.
## Evaluation Results (`evals/run_evals.mjs`)

| Metric | Initial Run | Final Run (Post-Fix) |
| --- | --- | --- |
| Sample Intents Evaluated | 25 | 25 |
| Completed Intents (API Errors) | 18 (7 HTTP 500/429) | 25 (0 errors) |
| Task Success Rate | 72.0% | **100.0%** |
| Constraint Violations (Diet / Allergen / Unconfirmed Order) | 0 | **0** |
| Average Tool Calls / Intent | 4.61 | **5.08** |
| Average Latency | 15,417 ms | **17,692 ms** |
| Total / Avg Cost (USD) | $0.063015 / $0.003501 | **$0.108289 / $0.004332** |

### Eval Failure & Fix Log
- **Observed failure:** Two issues showed up in early eval runs: (1) the harness initially missed the `text` field in `intents.json` (16% pass), and (2) once fixed, multi-tool turns burst past Gemini's free-tier rate limit (`429`), causing 7/25 intents to return HTTP 500 (72.0% pass, 0 constraint violations).
- **Root cause & fix:** Updated `evals/run_evals.mjs` to read `item.text`, `item.profile`, and `item.expect` directly, and added 4-attempt exponential backoff retry on HTTP `429`/`503` inside `AgentService.java`. Re-running all 25 intents reached **100.0% completion with 0 constraint violations**.
