# Twiggy Genie — System Architecture

## High-Level Architecture

```text
+---------------------------+        +-----------------------------------+
|  React Native (Expo Web)  |        | External MCP Clients              |
|  Auth · Chat · Cart ·     |        | (Claude Desktop / Cursor /        |
|  Visible Tool Trace       |        |  MCP Inspector / Eval Harness)    |
+-------------+-------------+        +-----------------+-----------------+
              | REST (/api/*)                          | Streamable HTTP (/mcp)
              | Authorization: Bearer <token>          | Authorization: Bearer <token>
              v                                        v
+------------------------------------------------------------------------+
|                Spring Boot Monolith (Java 17 + Spring AI)              |
|                                                                        |
|  +-----------------------+          +-------------------------------+  |
|  |   ApiController       |          |  BearerAuthFilter ->          |  |
|  |   /api/eval/token     |          |  UserContext (ThreadLocal) -> |  |
|  |   /api/auth/*         |          |  TwiggyMcpTools (/mcp)        |  |
|  |   /api/restaurants    |          +---------------+---------------+  |
|  |   /api/cart, /orders  |                          |                  |
|  |   /api/chat (+stream) |                          |                  |
|  +-----------+-----------+                          |                  |
|              |                                      |                  |
|              v                                      |                  |
|  +-----------------------+                          |                  |
|  |    AgentService       |                          |                  |
|  |  (Gemini Function     |                          |                  |
|  |   Calling + History)  |                          |                  |
|  +-----------+-----------+                          |                  |
|              |              Shared Tool Surface     |                  |
|              +------------------+-------------------+                  |
|                                 v                                      |
|  +------------------------------------------------------------------+  |
|  |     CommerceService  <---------->  GuardrailService (In Code)    |  |
|  |  • Search & ETA (prep + 4*km)      • Diet hierarchy enforcement  |  |
|  |  • Cart & SHA-256 cart_hash        • Allergen token matching     |  |
|  |  • Confirmation ID (5m, 1-use)     • Closed restaurant blocking  |  |
|  |  • Order lifecycle simulator       • > ₹2,000 hard approval gate |  |
|  |                                    • Prompt-injection redaction  |  |
|  +----------------------------------+-------------------------------+  |
|                                     | Spring Data JPA                  |
+-------------------------------------+----------------------------------+
                                      v
                        +---------------------------+
                        |         MySQL 8           |
                        | users · restaurants ·     |
                        | dishes · cart_items ·     |
                        | confirmations · orders ·  |
                        | chat_messages             |
                        +---------------------------+
```

---

## Data Model (MySQL)

| Table | Key Columns | Purpose |
| --- | --- | --- |
| `users` | `id`, `email`, `password_hash`, `token`, `city`, `diet`, `allergens_json`, `budget` | User auth, Bearer token, dietary & safety profile |
| `restaurants` | `id`, `name`, `city`, `cuisine`, `rating`, `is_open`, `distance_km`, `avg_prep_time_min`, `description` | Seeded catalog (120 restaurants) |
| `dishes` | `id`, `restaurant_id`, `name`, `price`, `diet`, `spice_level`, `allergens_json`, `prep_time_min`, `description` | Seeded menu catalog (3,000 dishes) |
| `cart_items` | `id`, `user_id`, `dish_id`, `qty` (unique `user_id, dish_id`) | Per-user isolated shopping cart |
| `confirmations` | `id`, `user_id`, `cart_hash`, `total`, `items_json`, `requires_high_value_confirm`, `expires_at_epoch_sec`, `used` | Single-use, cart-locked order confirmation tokens |
| `orders` | `id`, `user_id`, `restaurant_name`, `items_json`, `total`, `status`, `eta_min`, `created_at_epoch_sec` | Placed orders & time-based lifecycle simulation |
| `chat_messages` | `id`, `user_id`, `role`, `content`, `tools_json`, `created_at_epoch_sec` | Persistent multi-turn conversation history |

---

## Key Security & Design Decisions

### 1. Why `confirmation_id` Lives in Code (Not Just the Prompt)
LLMs are probabilistic and can be manipulated by prompt injections or hallucinate confirmation. In `CommerceService`:
- `preview_order` computes a **SHA-256 `cart_hash`** of the current cart and persists a `confirmation_id` scoped to `user_id` with a **5-minute TTL** and `used=false`.
- `place_order` rejects any request where the `confirmation_id` is missing, belongs to another user, is expired, was already used, or where the cart changed after preview.
- Orders exceeding **₹2,000** set `requires_high_value_confirm=true` and are rejected unless `confirm_high_value=true` is explicitly passed after user re-confirmation.

### 2. Defense-in-Depth Guardrails (`GuardrailService`)
- **Diet & Allergen Enforcement:** Checked on `add_to_cart`, re-checked on `preview_order`, and re-checked on `place_order` (protects against profile changes mid-session). Handles pluralization (`peanut`/`peanuts`) and avoids false positives (`coconut` vs `nut`).
- **Prompt Injection Defense:** All restaurant and dish descriptions pass through `sanitizeUntrustedText`, which strips known instruction-override patterns and tags them `[UNTRUSTED_DATA]`. Even if a novel injection bypasses regex sanitization, the model still cannot bypass code-level diet, allergen, closed-restaurant, or `confirmation_id` gates.

### 3. Per-User Isolation on `/mcp`
`BearerAuthFilter` intercepts all `/mcp` requests, validates `Authorization: Bearer <token>` against MySQL, binds the `UserEntity` to a request-scoped `ThreadLocal` (`UserContext`), and clears it in a `finally` block. Tool schemas never accept a `user_id` argument from the model, preventing cross-user access.

### 4. Trade-offs
- **Single Spring Boot monolith** hosts REST, MCP (`/mcp`), and the Genie agent in one JVM process: eliminates cross-service latency and simplifies deployment, at the cost of coupling API and agent scaling.
- **Time-based deterministic order simulator** (`PLACED -> ACCEPTED -> PREPARING -> OUT_FOR_DELIVERY -> DELIVERED`, 15s per stage) avoids background scheduler drift across stateless restarts while giving instant live tracking.
