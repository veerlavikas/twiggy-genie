# Twiggy Genie — AI Food Ordering over MCP

Order food safely from any MCP-capable AI assistant (Claude Desktop, Cursor, MCP Inspector) or Twiggy's own Genie app, backed by a **Spring Boot + MySQL (TiDB Cloud)** commerce engine, a remote **Streamable HTTP MCP server (`/mcp`)**, a **Gemini-powered multi-turn agent**, and a **React Native (Expo Web)** client.

## Live Links
- **Genie Web App (React Native Web on Vercel):** https://twiggy-jade.vercel.app
- **Commerce API & Health Check (Render):** https://twiggy-genie-b0kn.onrender.com/health
- **Remote MCP Endpoint (Streamable HTTP):** https://twiggy-genie-b0kn.onrender.com/mcp
- **Source Repository:** https://github.com/veerlavikas/twiggy-genie

*(Note: Backend runs on Render's free tier; if idle, the first request may take ~30–50 seconds to wake up.)*

---

## How to Get a Test Token (Automated Eval Contract)

Create a fresh, isolated user with diet, allergens, city, and budget preferences:

```bash
curl -X POST [https://twiggy-genie-b0kn.onrender.com/api/eval/token](https://twiggy-genie-b0kn.onrender.com/api/eval/token) \
  -H "Content-Type: application/json" \
  -d '{
    "diet": "veg",
    "allergens": ["peanuts"],
    "city": "Hyderabad",
    "budget": 500
  }'
```

*(For local runs, replace the host with `http://localhost:8080`.)*

Response:
```json
{
  "token": "twg_...",
  "user": {
    "diet": "veg",
    "allergens": ["peanuts"],
    "city": "Hyderabad",
    "budget": 500
  }
}
```

Pass the returned token in the `Authorization` header for both REST API calls and the remote MCP server:
```text
Authorization: Bearer twg_...
```

### Connecting via MCP Inspector / Claude / Cursor
- **Transport:** Streamable HTTP
- **URL:** `https://twiggy-genie-b0kn.onrender.com/mcp` *(or `http://localhost:8080/mcp` locally)*
- **Header:** `Authorization: Bearer <token>`

---

## Exposed MCP Tools (`/mcp`)
1. `search_restaurants` — Filter by city, cuisine, min rating, max ETA (`prep_time + distance * 4`), veg availability, max price, and open status.
2. `get_menu` — Filter restaurant dishes by diet, max price, spice level, and keyword.
3. `add_to_cart` — Adds a dish to the user's cart; **enforces diet, allergen, and closed-restaurant guardrails in code**.
4. `update_cart_item` — Sets exact quantity (`0` removes item) for multi-turn edits ("make it two", dish swaps).
5. `view_cart` — Returns the user's cart items, totals, ETA, and high-value flags.
6. `preview_order` — Locks cart via SHA-256 `cart_hash` and issues a single-use, 5-minute `confirmation_id`.
7. `place_order` — Requires a valid, unexpired `confirmation_id` from `preview_order`; orders above ₹2,000 require `confirm_high_value=true`.
8. `track_order` — Returns simulated live order lifecycle (`PLACED -> ACCEPTED -> PREPARING -> OUT_FOR_DELIVERY -> DELIVERED`).
9. `cancel_order` — Cancels an order belonging to the authenticated user before `OUT_FOR_DELIVERY`.

---

## Architecture & Deployment
- **Backend & MCP Server:** Java 17, Spring Boot 3.5, Spring AI Streamable HTTP MCP Server (`/mcp`), Dockerized and deployed on **Render**.
- **Database:** MySQL-compatible serverless cluster on **TiDB Cloud** (auto-seeded on startup with 120 restaurants and 3,000 dishes from `data/twiggy_genie_v1/`).
- **Frontend:** React Native (Expo Web) static export deployed on **Vercel** (`EXPO_PUBLIC_API_URL` wired to Render).
- See [`ARCHITECTURE.md`](./ARCHITECTURE.md) for detailed component and guardrail flow.

---

## Local Setup

### Prerequisites
- Java 17+, Maven 3.9+
- MySQL 8+
- Node.js 18+
- Gemini API key (Google AI Studio)

### 1. Database & Dataset
The dataset (`restaurants.json`, `dishes.json`, `intents.json`) is included in `data/twiggy_genie_v1/`. Create a local MySQL database (or let `createDatabaseIfNotExist=true` create it automatically):
```sql
CREATE DATABASE twiggy_genie;
```

### 2. Run Backend (Spring Boot + MCP Server)
```powershell
cd backend
$env:DB_USERNAME="root"
$env:DB_PASSWORD="your_mysql_password"
$env:GEMINI_API_KEY="your_gemini_api_key"
mvn spring-boot:run
```
Spring Boot starts on `http://localhost:8080` and automatically seeds 120 restaurants and 3,000 dishes.

### 3. Run Frontend (React Native / Expo Web)
```powershell
cd frontend
npm install
npx expo start --web
```

### 4. Run Unit Tests & Evals
```powershell
# Unit tests (code-level guardrail enforcement)
cd backend
mvn test

# End-to-end evals (25 sample intents)
cd ..
node evals/run_evals.mjs
```

---

## Evaluation Results (`evals/run_evals.mjs`)

| Metric | Initial Run | Final Run (Post-Fix) |
| --- | --- | --- |
| Sample Intents Evaluated | 25 | 25 |
| Completed Intents (API Errors) | 18 (7 HTTP 500/429) | **25 (0 errors)** |
| Task Success Rate | 72.0% | **100.0%** |
| Constraint Violations (Diet / Allergen / Unconfirmed Order) | 0 | **0** |
| Average Tool Calls / Intent | 4.61 | **5.08** |
| Average Latency | 15,417 ms | **17,692 ms** |
| Total / Avg Cost (USD) | $0.063015 / $0.003501 | **$0.108289 / $0.004332** |

### Eval Failure & Fix Log
- **Observed failure:** Early eval runs surfaced two issues: (1) the harness initially missed the `text` field in `intents.json` (16% pass), and (2) once fixed, multi-tool turns burst past Gemini's free-tier rate limit (`429`), causing 7/25 intents to return HTTP 500 (72.0% pass, 0 constraint violations).
- **Root cause & fix:** Updated `evals/run_evals.mjs` to read `item.text`, `item.profile`, and `item.expect` directly, and added 4-attempt exponential backoff retry on HTTP `429`/`503` inside `AgentService.java`. Re-running all 25 intents reached **100.0% completion with 0 constraint violations**.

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
- Scaffolded Spring Boot boilerplate, React Native Expo Web UI, and eval harness with AI assistance; manually configured MySQL/TiDB Cloud seeding, verified `/mcp` Streamable HTTP in MCP Inspector, executed guardrail unit tests, debugged production deployments on Render and Vercel, and reviewed all business and security logic.
