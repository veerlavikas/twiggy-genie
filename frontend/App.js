import React, { useEffect, useRef, useState } from "react";
import {
  View,
  Text,
  TextInput,
  TouchableOpacity,
  ScrollView,
  StyleSheet,
  ActivityIndicator,
  Platform,
  Alert,
  KeyboardAvoidingView,
  useWindowDimensions,
} from "react-native";
import { StatusBar } from "expo-status-bar";

const DEFAULT_API_BASE = (
  process.env.EXPO_PUBLIC_API_URL || "http://localhost:8080"
).replace(/\/+$/, "");

const STORAGE_KEY = "twiggy_genie_session_v1";
const DIETS = ["veg", "jain", "eggetarian", "nonveg"];
const ORDER_STEPS = ["PLACED", "ACCEPTED", "PREPARING", "OUT_FOR_DELIVERY", "DELIVERED"];
const STEP_LABELS = {
  PLACED: "Placed",
  ACCEPTED: "Accepted",
  PREPARING: "Preparing",
  OUT_FOR_DELIVERY: "On the way",
  DELIVERED: "Delivered",
};

const SUGGESTIONS = [
  "Spicy veg meal under \u20B9300 in 30 min",
  "Light Jain lunch nearby",
  "Preview my current order",
  "Yes, confirm and place order",
];

function notify(message) {
  if (Platform.OS === "web") {
    window.alert(message);
  } else {
    Alert.alert("Twiggy Genie", message);
  }
}

function readStoredSession() {
  if (Platform.OS !== "web") return null;
  try {
    const raw = window.localStorage.getItem(STORAGE_KEY);
    return raw ? JSON.parse(raw) : null;
  } catch {
    return null;
  }
}

function writeStoredSession(session) {
  if (Platform.OS !== "web") return;
  try {
    if (!session) {
      window.localStorage.removeItem(STORAGE_KEY);
    } else {
      window.localStorage.setItem(STORAGE_KEY, JSON.stringify(session));
    }
  } catch {
    // Ignore storage quota or private browsing errors
  }
}

async function safeJson(res) {
  const text = await res.text();
  if (!text) return {};
  try {
    return JSON.parse(text);
  } catch {
    return { _raw: text };
  }
}

function formatMessageText(text) {
  const lines = String(text || "").split("\n");
  return lines.map((line, lineIdx) => {
    const parts = line.split(/(\*\*[^*]+\*\*|`[^`]+`)/g);
    return (
      <Text key={lineIdx}>
        {parts.map((part, i) => {
          if (part.startsWith("**") && part.endsWith("**") && part.length > 4) {
            return (
              <Text key={i} style={{ fontWeight: "700" }}>
                {part.slice(2, -2)}
              </Text>
            );
          }
          if (part.startsWith("`") && part.endsWith("`") && part.length > 2) {
            return (
              <Text key={i} style={styles.inlineCode}>
                {part.slice(1, -1)}
              </Text>
            );
          }
          return <Text key={i}>{part}</Text>;
        })}
        {lineIdx < lines.length - 1 ? "\n" : ""}
      </Text>
    );
  });
}

function OrderProgress({ status }) {
  if (status === "CANCELLED") {
    return (
      <View style={styles.cancelledStrip}>
        <Text style={styles.cancelledText}>Order cancelled</Text>
      </View>
    );
  }
  const idx = Math.max(0, ORDER_STEPS.indexOf(status));
  return (
    <View style={styles.progressWrap}>
      <View style={styles.progressTrack}>
        {ORDER_STEPS.map((step, i) => (
          <View
            key={step}
            style={[
              styles.progressSeg,
              i <= idx ? styles.progressSegDone : styles.progressSegIdle,
            ]}
          />
        ))}
      </View>
      <Text style={styles.progressLabel}>
        {STEP_LABELS[status] || status} ({idx + 1}/{ORDER_STEPS.length})
      </Text>
    </View>
  );
}

export default function App() {
  const { width } = useWindowDimensions();
  const isDesktop = width >= 880;
  const chatScrollRef = useRef(null);

  const [apiBase, setApiBase] = useState(DEFAULT_API_BASE);
  const [showServerConfig, setShowServerConfig] = useState(false);
  const [serverState, setServerState] = useState("checking"); // checking | ready | offline

  const [token, setToken] = useState("");
  const [user, setUser] = useState(null);
  const [authMode, setAuthMode] = useState("login");
  const [authLoading, setAuthLoading] = useState(false);
  const [authError, setAuthError] = useState("");

  const [email, setEmail] = useState("");
  const [password, setPassword] = useState("");
  const [city, setCity] = useState("Hyderabad");
  const [diet, setDiet] = useState("veg");
  const [allergens, setAllergens] = useState("peanuts");
  const [budget, setBudget] = useState("500");

  const [messages, setMessages] = useState([
    {
      id: "welcome",
      role: "assistant",
      text: "What are you in the mood for? Share a dish, budget, spice level, or delivery time and I will check open menus against your dietary profile.",
      tools: [],
    },
  ]);
  const [expandedTraces, setExpandedTraces] = useState({});
  const [input, setInput] = useState("");
  const [cart, setCart] = useState({ items: [], total: 0, estimated_eta_min: 0 });
  const [orders, setOrders] = useState([]);
  const [activeTab, setActiveTab] = useState("chat");
  const [sideTab, setSideTab] = useState("cart");
  const [sending, setSending] = useState(false);
  const [updatingDishId, setUpdatingDishId] = useState("");

  const cleanBase = apiBase.trim().replace(/\/+$/, "");

  const headers = (tok = token) => ({
    "Content-Type": "application/json",
    Authorization: `Bearer ${tok}`,
  });

  // Restore saved web session on mount
  useEffect(() => {
    const saved = readStoredSession();
    if (saved?.token && saved?.user) {
      setToken(saved.token);
      setUser(saved.user);
      if (saved.apiBase && !process.env.EXPO_PUBLIC_API_URL) {
        setApiBase(saved.apiBase);
      }
    }
  }, []);

  // Wake up backend (useful on Render free tier) and show connection health
  useEffect(() => {
    let active = true;
    const ping = async () => {
      setServerState("checking");
      try {
        const ctrl = new AbortController();
        const timer = setTimeout(() => ctrl.abort(), 12000);
        const res = await fetch(`${cleanBase}/health`, { signal: ctrl.signal });
        clearTimeout(timer);
        if (active) setServerState(res.ok ? "ready" : "offline");
      } catch {
        if (active) setServerState("offline");
      }
    };
    ping();
    return () => {
      active = false;
    };
  }, [cleanBase]);

  const scrollChatToBottom = () => {
    setTimeout(() => {
      chatScrollRef.current?.scrollToEnd({ animated: true });
    }, 60);
  };

  useEffect(() => {
    scrollChatToBottom();
  }, [messages, sending]);

  const signOut = () => {
    setToken("");
    setUser(null);
    setCart({ items: [], total: 0, estimated_eta_min: 0 });
    setOrders([]);
    setExpandedTraces({});
    setMessages([
      {
        id: "welcome",
        role: "assistant",
        text: "What are you in the mood for? Share a dish, budget, spice level, or delivery time and I will check open menus against your dietary profile.",
        tools: [],
      },
    ]);
    writeStoredSession(null);
  };

  const refreshState = async (tok = token) => {
    if (!tok) return;
    try {
      const [cRes, oRes] = await Promise.all([
        fetch(`${cleanBase}/api/cart`, { headers: headers(tok) }),
        fetch(`${cleanBase}/api/orders`, { headers: headers(tok) }),
      ]);
      if (cRes.status === 401 || oRes.status === 401) {
        signOut();
        return;
      }
      if (cRes.ok) setCart(await safeJson(cRes));
      if (oRes.ok) {
        const list = await safeJson(oRes);
        if (Array.isArray(list)) setOrders(list);
      }
    } catch {
      // Transient polling error; retry on next tick
    }
  };

  useEffect(() => {
    if (!token) return;
    refreshState(token);
    const id = setInterval(() => refreshState(token), 5000);
    return () => clearInterval(id);
  }, [token, cleanBase]);

  const parseAllergenList = () =>
    allergens
      .split(",")
      .map((s) => s.trim())
      .filter(Boolean);

  const handleAuth = async () => {
    setAuthError("");
    if (!email.trim() || !password) {
      setAuthError("Enter both email and password.");
      return;
    }
    setAuthLoading(true);
    const endpoint = authMode === "signup" ? "/api/auth/signup" : "/api/auth/login";
    const body =
      authMode === "signup"
        ? {
            email: email.trim(),
            password,
            city: city.trim() || "Hyderabad",
            diet,
            allergens: parseAllergenList(),
            budget: Math.max(100, Number(budget) || 500),
          }
        : { email: email.trim(), password };

    try {
      const res = await fetch(`${cleanBase}${endpoint}`, {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify(body),
      });
      const data = await safeJson(res);
      if (!res.ok) {
        setAuthError(
          data.message ||
            data.detail ||
            data.error ||
            `Request failed (HTTP ${res.status}).`
        );
        return;
      }
      setToken(data.token);
      setUser(data.user);
      writeStoredSession({ token: data.token, user: data.user, apiBase: cleanBase });
      refreshState(data.token);
    } catch {
      setAuthError(
        `Could not reach ${cleanBase}. If the backend was sleeping, wait 15 seconds and retry.`
      );
    } finally {
      setAuthLoading(false);
    }
  };

  const handleDemoSession = async () => {
    setAuthError("");
    setAuthLoading(true);
    try {
      const res = await fetch(`${cleanBase}/api/eval/token`, {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({
          diet,
          allergens: parseAllergenList(),
          city: city.trim() || "Hyderabad",
          budget: Math.max(100, Number(budget) || 500),
        }),
      });
      const data = await safeJson(res);
      if (!res.ok) {
        setAuthError(
          data.message || data.detail || `Could not start guest session (HTTP ${res.status}).`
        );
        return;
      }
      setToken(data.token);
      setUser(data.user);
      writeStoredSession({ token: data.token, user: data.user, apiBase: cleanBase });
      refreshState(data.token);
    } catch {
      setAuthError(
        `Could not reach ${cleanBase}. If the backend is cold-starting, try again in a few seconds.`
      );
    } finally {
      setAuthLoading(false);
    }
  };

  const sendMessage = async (overrideText) => {
    const text = (overrideText ?? input).trim();
    if (!text || !token || sending) return;

    const userMsgId = `u_${Date.now()}`;
    setInput("");
    setMessages((prev) => [...prev, { id: userMsgId, role: "user", text, tools: [] }]);
    setSending(true);

    try {
      const res = await fetch(`${cleanBase}/api/chat`, {
        method: "POST",
        headers: headers(),
        body: JSON.stringify({ message: text }),
      });
      if (res.status === 401) {
        signOut();
        notify("Your session expired. Please sign in again.");
        return;
      }
      const data = await safeJson(res);
      if (!res.ok) {
        const errText =
          res.status === 502 || res.status === 503 || res.status === 504
            ? "The server is waking up or busy right now. Please send that again in a few seconds."
            : data.message || data.detail || data.error || `Request failed (HTTP ${res.status}).`;
        setMessages((prev) => [
          ...prev,
          { id: `e_${Date.now()}`, role: "assistant", text: errText, tools: [], isError: true },
        ]);
      } else {
        setMessages((prev) => [
          ...prev,
          {
            id: `a_${Date.now()}`,
            role: "assistant",
            text: data.reply || "Done.",
            tools: Array.isArray(data.tool_calls) ? data.tool_calls : [],
            latencyMs: data.latency_ms,
          },
        ]);
        if (data.cart) setCart(data.cart);
        refreshState();
      }
    } catch {
      setMessages((prev) => [
        ...prev,
        {
          id: `e_${Date.now()}`,
          role: "assistant",
          text: "Network connection interrupted. Check your connection and try again.",
          tools: [],
          isError: true,
        },
      ]);
    } finally {
      setSending(false);
    }
  };

  const updateQty = async (dishId, nextQty) => {
    setUpdatingDishId(dishId);
    try {
      const res = await fetch(`${cleanBase}/api/cart/items/${dishId}`, {
        method: "PATCH",
        headers: headers(),
        body: JSON.stringify({ qty: nextQty }),
      });
      if (res.ok) {
        setCart(await safeJson(res));
      } else {
        const err = await safeJson(res);
        notify(err.message || err.detail || "Could not update cart item.");
      }
    } catch {
      notify("Could not update cart right now.");
    } finally {
      setUpdatingDishId("");
    }
  };

  const toggleTrace = (id) => {
    setExpandedTraces((prev) => ({ ...prev, [id]: !prev[id] }));
  };

  const renderCartPane = () => {
    const items = Array.isArray(cart.items) ? cart.items : [];
    return (
      <ScrollView style={styles.scroll} contentContainerStyle={styles.panelBody}>
        {items.length === 0 ? (
          <View style={styles.emptyState}>
            <Text style={styles.emptyTitle}>Cart is empty</Text>
            <Text style={styles.emptyCopy}>
              Items you select in chat will appear here with live totals and ETA.
            </Text>
          </View>
        ) : (
          <>
            {items.map((item) => {
              const busy = updatingDishId === item.dish_id;
              return (
                <View key={item.dish_id} style={styles.card}>
                  <View style={styles.cardTop}>
                    <View style={{ flex: 1, paddingRight: 10 }}>
                      <Text style={styles.cardTitle}>{item.name}</Text>
                      <Text style={styles.cardMeta}>
                        {item.restaurant_name} {"\u00B7"} {String(item.diet || "").toUpperCase()}
                      </Text>
                    </View>
                    <Text style={styles.cardPrice}>{"\u20B9"}{item.line_total}</Text>
                  </View>

                  <View style={styles.qtyRow}>
                    <View style={styles.stepper}>
                      <TouchableOpacity
                        style={styles.stepBtn}
                        disabled={busy}
                        onPress={() => updateQty(item.dish_id, item.qty - 1)}
                      >
                        <Text style={styles.stepBtnText}>-</Text>
                      </TouchableOpacity>
                      <Text style={styles.stepVal}>{busy ? "..." : item.qty}</Text>
                      <TouchableOpacity
                        style={styles.stepBtn}
                        disabled={busy}
                        onPress={() => updateQty(item.dish_id, item.qty + 1)}
                      >
                        <Text style={styles.stepBtnText}>+</Text>
                      </TouchableOpacity>
                    </View>

                    <TouchableOpacity
                      disabled={busy}
                      onPress={() => updateQty(item.dish_id, 0)}
                    >
                      <Text style={styles.removeLink}>Remove</Text>
                    </TouchableOpacity>
                  </View>
                </View>
              );
            })}

            <View style={styles.billBox}>
              <View style={styles.billRow}>
                <Text style={styles.billLabel}>Estimated delivery</Text>
                <Text style={styles.billVal}>{cart.estimated_eta_min || 0} min</Text>
              </View>
              <View style={[styles.billRow, styles.billTotalRow]}>
                <Text style={styles.billTotalLabel}>Order total</Text>
                <Text style={styles.billTotalVal}>{"\u20B9"}{cart.total}</Text>
              </View>
              {cart.exceeds_user_budget && (
                <Text style={styles.noticeAmber}>
                  Above your {"\u20B9"}{user?.budget} budget preference.
                </Text>
              )}
              {cart.requires_high_value_confirm && (
                <Text style={styles.noticeAmber}>
                  Orders over {"\u20B9"}2,000 require explicit confirmation before placement.
                </Text>
              )}
            </View>

            <TouchableOpacity
              style={[styles.primaryBtn, sending && styles.btnDisabled]}
              disabled={sending}
              onPress={() => {
                if (!isDesktop) setActiveTab("chat");
                sendMessage("Please preview my order.");
              }}
            >
              <Text style={styles.primaryBtnText}>Preview Order</Text>
            </TouchableOpacity>
          </>
        )}
      </ScrollView>
    );
  };

  const renderOrdersPane = () => (
    <ScrollView style={styles.scroll} contentContainerStyle={styles.panelBody}>
      {orders.length === 0 ? (
        <View style={styles.emptyState}>
          <Text style={styles.emptyTitle}>No orders placed</Text>
          <Text style={styles.emptyCopy}>
            Confirmed orders update automatically here through delivery.
          </Text>
        </View>
      ) : (
        orders.map((o) => {
          const orderId = o.id || o.order_id;
          const canCancel = o.status === "PLACED" || o.status === "ACCEPTED";
          return (
            <View key={orderId} style={styles.card}>
              <View style={styles.cardTop}>
                <View style={{ flex: 1, paddingRight: 8 }}>
                  <Text style={styles.cardTitle}>{o.restaurant_name}</Text>
                  <Text style={styles.cardMeta}>
                    {orderId} {"\u00B7"} ETA {o.eta_min} min
                  </Text>
                </View>
                <Text style={styles.cardPrice}>{"\u20B9"}{o.total}</Text>
              </View>

              <OrderProgress status={o.status} />

              {canCancel && (
                <TouchableOpacity
                  style={styles.cancelBtn}
                  disabled={sending}
                  onPress={() => {
                    if (!isDesktop) setActiveTab("chat");
                    sendMessage(`Cancel order ${orderId}`);
                  }}
                >
                  <Text style={styles.cancelBtnText}>Cancel Order</Text>
                </TouchableOpacity>
              )}
            </View>
          );
        })
      )}
    </ScrollView>
  );

  // ---------------- AUTH VIEW ----------------
  if (!token) {
    return (
      <View style={styles.page}>
        <StatusBar style="dark" />
        <ScrollView
          style={styles.scroll}
          contentContainerStyle={styles.authContainer}
          keyboardShouldPersistTaps="handled"
        >
          <View style={styles.authCard}>
            <View style={styles.authHeader}>
              <Text style={styles.wordmark}>Twiggy Genie</Text>
              <View style={styles.statusPill}>
                <View
                  style={[
                    styles.statusDot,
                    serverState === "ready"
                      ? styles.dotGreen
                      : serverState === "checking"
                      ? styles.dotAmber
                      : styles.dotRed,
                  ]}
                />
                <Text style={styles.statusText}>
                  {serverState === "ready"
                    ? "Online"
                    : serverState === "checking"
                    ? "Connecting"
                    : "Offline"}
                </Text>
              </View>
            </View>

            <Text style={styles.authSub}>
              Sign in or start a guest session with your dietary preferences.
            </Text>

            <View style={styles.segment}>
              <TouchableOpacity
                style={[styles.segmentBtn, authMode === "login" && styles.segmentBtnActive]}
                onPress={() => {
                  setAuthMode("login");
                  setAuthError("");
                }}
              >
                <Text style={authMode === "login" ? styles.segmentTextActive : styles.segmentText}>
                  Sign in
                </Text>
              </TouchableOpacity>
              <TouchableOpacity
                style={[styles.segmentBtn, authMode === "signup" && styles.segmentBtnActive]}
                onPress={() => {
                  setAuthMode("signup");
                  setAuthError("");
                }}
              >
                <Text style={authMode === "signup" ? styles.segmentTextActive : styles.segmentText}>
                  Create account
                </Text>
              </TouchableOpacity>
            </View>

            <Text style={styles.label}>Email</Text>
            <TextInput
              style={styles.input}
              placeholder="name@example.com"
              placeholderTextColor="#a1a1aa"
              value={email}
              onChangeText={setEmail}
              autoCapitalize="none"
              keyboardType="email-address"
            />

            <Text style={styles.label}>Password</Text>
            <TextInput
              style={styles.input}
              placeholder="Password"
              placeholderTextColor="#a1a1aa"
              value={password}
              onChangeText={setPassword}
              secureTextEntry
            />

            <View style={styles.divider} />
            <Text style={styles.microHeader}>DIETARY & DELIVERY PREFERENCES</Text>

            <View style={styles.chipRow}>
              {DIETS.map((d) => (
                <TouchableOpacity
                  key={d}
                  onPress={() => setDiet(d)}
                  style={[styles.chip, diet === d && styles.chipActive]}
                >
                  <Text style={diet === d ? styles.chipTextActive : styles.chipText}>
                    {d.toUpperCase()}
                  </Text>
                </TouchableOpacity>
              ))}
            </View>

            <View style={styles.twoCol}>
              <View style={{ flex: 1 }}>
                <Text style={styles.label}>City</Text>
                <TextInput
                  style={styles.input}
                  placeholder="Hyderabad"
                  placeholderTextColor="#a1a1aa"
                  value={city}
                  onChangeText={setCity}
                />
              </View>
              <View style={{ width: 110 }}>
                <Text style={styles.label}>Budget ({"\u20B9"})</Text>
                <TextInput
                  style={styles.input}
                  placeholder="500"
                  placeholderTextColor="#a1a1aa"
                  value={budget}
                  onChangeText={setBudget}
                  keyboardType="numeric"
                />
              </View>
            </View>

            <Text style={styles.label}>Allergens (comma-separated)</Text>
            <TextInput
              style={styles.input}
              placeholder="peanuts, shellfish, dairy"
              placeholderTextColor="#a1a1aa"
              value={allergens}
              onChangeText={setAllergens}
            />

            {!!authError && (
              <View style={styles.errorBanner}>
                <Text style={styles.errorBannerText}>{authError}</Text>
              </View>
            )}

            <TouchableOpacity
              style={[styles.primaryBtn, authLoading && styles.btnDisabled]}
              disabled={authLoading}
              onPress={handleAuth}
            >
              {authLoading ? (
                <ActivityIndicator size="small" color="#ffffff" />
              ) : (
                <Text style={styles.primaryBtnText}>
                  {authMode === "signup" ? "Create Account" : "Sign In"}
                </Text>
              )}
            </TouchableOpacity>

            <TouchableOpacity
              style={[styles.secondaryBtn, authLoading && styles.btnDisabled]}
              disabled={authLoading}
              onPress={handleDemoSession}
            >
              <Text style={styles.secondaryBtnText}>
                Continue as Guest ({diet.toUpperCase()} {"\u00B7"} {city || "Hyderabad"})
              </Text>
            </TouchableOpacity>

            <TouchableOpacity
              style={styles.serverToggle}
              onPress={() => setShowServerConfig((v) => !v)}
            >
              <Text style={styles.serverToggleText}>
                {showServerConfig ? "Hide server settings" : "Server settings"}
              </Text>
            </TouchableOpacity>

            {showServerConfig && (
              <View style={{ marginTop: 8 }}>
                <Text style={styles.label}>API Endpoint</Text>
                <TextInput
                  style={[styles.input, { fontSize: 12 }]}
                  value={apiBase}
                  onChangeText={setApiBase}
                  autoCapitalize="none"
                  autoCorrect={false}
                />
              </View>
            )}
          </View>
        </ScrollView>
      </View>
    );
  }

  // ---------------- WORKSPACE VIEW ----------------
  return (
    <View style={styles.page}>
      <StatusBar style="dark" />
      <KeyboardAvoidingView
        style={styles.shell}
        behavior={Platform.OS === "ios" ? "padding" : undefined}
      >
        {/* Top Bar */}
        <View style={styles.header}>
          <View style={{ flex: 1, paddingRight: 12 }}>
            <Text style={styles.wordmarkSmall}>Twiggy Genie</Text>
            <Text style={styles.profileLine} numberOfLines={1}>
              {String(user?.diet || "").toUpperCase()} {"\u00B7"} {user?.city} {"\u00B7"} {"\u20B9"}
              {user?.budget} {"\u00B7"} Allergens:{" "}
              {user?.allergens?.length ? user.allergens.join(", ") : "None"}
            </Text>
          </View>

          <TouchableOpacity style={styles.signOutBtn} onPress={signOut}>
            <Text style={styles.signOutText}>Sign out</Text>
          </TouchableOpacity>
        </View>

        {/* Mobile Tab Strip */}
        {!isDesktop && (
          <View style={styles.tabStrip}>
            {[
              { key: "chat", label: "Order" },
              { key: "cart", label: `Cart (\u20B9${cart.total || 0})` },
              { key: "orders", label: `Orders (${orders.length})` },
            ].map((t) => (
              <TouchableOpacity
                key={t.key}
                onPress={() => setActiveTab(t.key)}
                style={[styles.tabItem, activeTab === t.key && styles.tabItemActive]}
              >
                <Text style={activeTab === t.key ? styles.tabLabelActive : styles.tabLabel}>
                  {t.label}
                </Text>
              </TouchableOpacity>
            ))}
          </View>
        )}

        {/* Main Columns */}
        <View style={styles.columns}>
          {(isDesktop || activeTab === "chat") && (
            <View style={styles.chatCol}>
              <ScrollView
                ref={chatScrollRef}
                style={styles.scroll}
                contentContainerStyle={styles.chatBody}
                keyboardShouldPersistTaps="handled"
                onContentSizeChange={scrollChatToBottom}
              >
                {messages.map((m) => {
                  const isUser = m.role === "user";
                  const showTrace = Boolean(expandedTraces[m.id]);
                  return (
                    <View
                      key={m.id}
                      style={[
                        styles.msgWrap,
                        isUser ? styles.msgWrapUser : styles.msgWrapBot,
                      ]}
                    >
                      <View
                        style={[
                          styles.bubble,
                          isUser
                            ? styles.bubbleUser
                            : m.isError
                            ? styles.bubbleError
                            : styles.bubbleBot,
                        ]}
                      >
                        <Text
                          style={isUser ? styles.textUser : styles.textBot}
                          selectable
                        >
                          {isUser ? m.text : formatMessageText(m.text)}
                        </Text>

                        {m.tools && m.tools.length > 0 && (
                          <View style={styles.traceBlock}>
                            <TouchableOpacity
                              onPress={() => toggleTrace(m.id)}
                              style={styles.traceToggle}
                            >
                              <Text style={styles.traceSummary}>
                                {m.tools.length} tool{" "}
                                {m.tools.length === 1 ? "call" : "calls"}
                                {m.latencyMs
                                  ? ` \u00B7 ${(m.latencyMs / 1000).toFixed(1)}s`
                                  : ""}
                              </Text>
                              <Text style={styles.traceAction}>
                                {showTrace ? "Hide" : "Details"}
                              </Text>
                            </TouchableOpacity>

                            {showTrace && (
                              <View style={styles.traceList}>
                                {m.tools.map((t, idx) => (
                                  <Text key={idx} style={styles.traceLine} selectable>
                                    {t.name}({JSON.stringify(t.args || {})})
                                  </Text>
                                ))}
                              </View>
                            )}
                          </View>
                        )}
                      </View>
                    </View>
                  );
                })}

                {sending && (
                  <View style={[styles.msgWrap, styles.msgWrapBot]}>
                    <View style={[styles.bubble, styles.bubbleBot, styles.typingRow]}>
                      <ActivityIndicator size="small" color="#ea580c" />
                      <Text style={styles.typingText}>Checking menus...</Text>
                    </View>
                  </View>
                )}
              </ScrollView>

              {/* Quick Suggestions */}
              <View style={styles.suggestWrap}>
                <ScrollView
                  horizontal
                  showsHorizontalScrollIndicator={false}
                  contentContainerStyle={styles.suggestContent}
                >
                  {SUGGESTIONS.map((s) => (
                    <TouchableOpacity
                      key={s}
                      style={styles.suggestChip}
                      disabled={sending}
                      onPress={() => sendMessage(s)}
                    >
                      <Text style={styles.suggestText}>{s}</Text>
                    </TouchableOpacity>
                  ))}
                </ScrollView>
              </View>

              {/* Composer */}
              <View style={styles.composer}>
                <TextInput
                  style={styles.composerInput}
                  placeholder="Ask for a dish, edit quantity, or confirm..."
                  placeholderTextColor="#a1a1aa"
                  value={input}
                  onChangeText={setInput}
                  onSubmitEditing={() => sendMessage()}
                  returnKeyType="send"
                  editable={!sending}
                />
                <TouchableOpacity
                  style={[
                    styles.sendBtn,
                    (sending || !input.trim()) && styles.btnDisabled,
                  ]}
                  disabled={sending || !input.trim()}
                  onPress={() => sendMessage()}
                >
                  <Text style={styles.sendBtnText}>Send</Text>
                </TouchableOpacity>
              </View>
            </View>
          )}

          {/* Desktop Sidebar */}
          {isDesktop && (
            <View style={styles.sideCol}>
              <View style={styles.tabStrip}>
                <TouchableOpacity
                  onPress={() => setSideTab("cart")}
                  style={[styles.tabItem, sideTab === "cart" && styles.tabItemActive]}
                >
                  <Text style={sideTab === "cart" ? styles.tabLabelActive : styles.tabLabel}>
                    Cart ({"\u20B9"}{cart.total || 0})
                  </Text>
                </TouchableOpacity>
                <TouchableOpacity
                  onPress={() => setSideTab("orders")}
                  style={[styles.tabItem, sideTab === "orders" && styles.tabItemActive]}
                >
                  <Text style={sideTab === "orders" ? styles.tabLabelActive : styles.tabLabel}>
                    Orders ({orders.length})
                  </Text>
                </TouchableOpacity>
              </View>
              {sideTab === "cart" ? renderCartPane() : renderOrdersPane()}
            </View>
          )}

          {/* Mobile Secondary Panes */}
          {!isDesktop && activeTab === "cart" && renderCartPane()}
          {!isDesktop && activeTab === "orders" && renderOrdersPane()}
        </View>
      </KeyboardAvoidingView>
    </View>
  );
}

const styles = StyleSheet.create({
  page: {
    flex: 1,
    backgroundColor: "#f4f3ef",
    ...(Platform.OS === "web"
      ? { height: "100vh", maxHeight: "100vh", overflow: "hidden" }
      : {}),
    paddingTop: Platform.OS === "ios" ? 48 : Platform.OS === "android" ? 28 : 0,
    paddingBottom: Platform.OS === "ios" ? 14 : 0,
  },
  shell: {
    flex: 1,
    width: "100%",
    maxWidth: 1120,
    alignSelf: "center",
    backgroundColor: "#ffffff",
    borderLeftWidth: Platform.OS === "web" ? 1 : 0,
    borderRightWidth: Platform.OS === "web" ? 1 : 0,
    borderColor: "#e4e4e7",
    ...(Platform.OS === "web" ? { height: "100%", overflow: "hidden" } : {}),
  },
  scroll: {
    flex: 1,
    minHeight: 0,
  },

  /* Auth */
  authContainer: {
    flexGrow: 1,
    justifyContent: "center",
    alignItems: "center",
    padding: 20,
  },
  authCard: {
    width: "100%",
    maxWidth: 420,
    backgroundColor: "#ffffff",
    borderRadius: 12,
    padding: 24,
    borderWidth: 1,
    borderColor: "#e4e4e7",
  },
  authHeader: {
    flexDirection: "row",
    justifyContent: "space-between",
    alignItems: "center",
    marginBottom: 6,
  },
  wordmark: { fontSize: 22, fontWeight: "700", color: "#18181b", letterSpacing: -0.4 },
  authSub: { fontSize: 13, color: "#71717a", marginBottom: 16, lineHeight: 19 },
  statusPill: {
    flexDirection: "row",
    alignItems: "center",
    gap: 6,
    paddingHorizontal: 8,
    paddingVertical: 3,
    borderRadius: 99,
    backgroundColor: "#f4f4f5",
  },
  statusDot: { width: 7, height: 7, borderRadius: 4 },
  dotGreen: { backgroundColor: "#16a34a" },
  dotAmber: { backgroundColor: "#d97706" },
  dotRed: { backgroundColor: "#dc2626" },
  statusText: { fontSize: 11, fontWeight: "600", color: "#52525b" },

  segment: {
    flexDirection: "row",
    backgroundColor: "#f4f4f5",
    borderRadius: 8,
    padding: 3,
    marginBottom: 14,
  },
  segmentBtn: { flex: 1, paddingVertical: 8, borderRadius: 6, alignItems: "center" },
  segmentBtnActive: { backgroundColor: "#ffffff", borderWidth: 1, borderColor: "#e4e4e7" },
  segmentText: { fontSize: 13, fontWeight: "500", color: "#71717a" },
  segmentTextActive: { fontSize: 13, fontWeight: "600", color: "#18181b" },

  label: { fontSize: 12, fontWeight: "500", color: "#52525b", marginBottom: 5 },
  microHeader: {
    fontSize: 11,
    fontWeight: "600",
    color: "#71717a",
    letterSpacing: 0.6,
    marginBottom: 10,
  },
  divider: { height: 1, backgroundColor: "#f4f4f5", marginVertical: 14 },
  input: {
    borderWidth: 1,
    borderColor: "#d4d4d8",
    borderRadius: 8,
    paddingHorizontal: 11,
    paddingVertical: 9,
    marginBottom: 10,
    backgroundColor: "#ffffff",
    color: "#18181b",
    fontSize: 14,
  },
  twoCol: { flexDirection: "row", gap: 10 },
  chipRow: { flexDirection: "row", flexWrap: "wrap", gap: 6, marginBottom: 12 },
  chip: {
    paddingVertical: 6,
    paddingHorizontal: 10,
    borderRadius: 6,
    borderWidth: 1,
    borderColor: "#e4e4e7",
    backgroundColor: "#fafafa",
  },
  chipActive: { backgroundColor: "#18181b", borderColor: "#18181b" },
  chipText: { fontSize: 11, fontWeight: "600", color: "#52525b" },
  chipTextActive: { fontSize: 11, fontWeight: "600", color: "#ffffff" },

  errorBanner: {
    backgroundColor: "#fef2f2",
    borderWidth: 1,
    borderColor: "#fecaca",
    borderRadius: 8,
    padding: 10,
    marginBottom: 10,
  },
  errorBannerText: { fontSize: 12, color: "#991b1b", lineHeight: 17 },

  primaryBtn: {
    backgroundColor: "#ea580c",
    paddingVertical: 11,
    borderRadius: 8,
    alignItems: "center",
    marginTop: 4,
  },
  primaryBtnText: { color: "#ffffff", fontWeight: "600", fontSize: 14 },
  secondaryBtn: {
    borderWidth: 1,
    borderColor: "#d4d4d8",
    backgroundColor: "#ffffff",
    paddingVertical: 10,
    borderRadius: 8,
    alignItems: "center",
    marginTop: 8,
  },
  secondaryBtnText: { color: "#18181b", fontWeight: "600", fontSize: 13 },
  btnDisabled: { opacity: 0.55 },
  serverToggle: { alignItems: "center", marginTop: 14 },
  serverToggleText: { fontSize: 12, color: "#71717a" },

  /* Header & Tabs */
  header: {
    flexDirection: "row",
    alignItems: "center",
    justifyContent: "space-between",
    paddingHorizontal: 18,
    paddingVertical: 12,
    backgroundColor: "#ffffff",
    borderBottomWidth: 1,
    borderColor: "#e4e4e7",
  },
  wordmarkSmall: { fontSize: 16, fontWeight: "700", color: "#18181b", letterSpacing: -0.3 },
  profileLine: { fontSize: 12, color: "#71717a", marginTop: 2 },
  signOutBtn: {
    paddingHorizontal: 10,
    paddingVertical: 6,
    borderRadius: 6,
    borderWidth: 1,
    borderColor: "#e4e4e7",
  },
  signOutText: { fontSize: 12, fontWeight: "500", color: "#52525b" },

  tabStrip: {
    flexDirection: "row",
    backgroundColor: "#ffffff",
    borderBottomWidth: 1,
    borderColor: "#e4e4e7",
  },
  tabItem: { flex: 1, paddingVertical: 11, alignItems: "center" },
  tabItemActive: { borderBottomWidth: 2, borderColor: "#ea580c" },
  tabLabel: { fontSize: 13, fontWeight: "500", color: "#71717a" },
  tabLabelActive: { fontSize: 13, fontWeight: "600", color: "#18181b" },

  /* Main Columns */
  columns: {
    flex: 1,
    flexDirection: "row",
    minHeight: 0,
    backgroundColor: "#faf9f6",
  },
  chatCol: {
    flex: 1,
    minHeight: 0,
    backgroundColor: "#faf9f6",
  },
  sideCol: {
    width: 340,
    minHeight: 0,
    borderLeftWidth: 1,
    borderColor: "#e4e4e7",
    backgroundColor: "#ffffff",
  },
  chatBody: { padding: 16, paddingBottom: 24 },
  panelBody: { padding: 16, paddingBottom: 28 },

  /* Chat Bubbles */
  msgWrap: { marginBottom: 12, width: "100%" },
  msgWrapUser: { alignItems: "flex-end" },
  msgWrapBot: { alignItems: "flex-start" },
  bubble: { paddingHorizontal: 14, paddingVertical: 10, borderRadius: 10, maxWidth: "84%" },
  bubbleUser: { backgroundColor: "#18181b" },
  bubbleBot: { backgroundColor: "#ffffff", borderWidth: 1, borderColor: "#e4e4e7" },
  bubbleError: { backgroundColor: "#fef2f2", borderWidth: 1, borderColor: "#fecaca" },
  textUser: { color: "#ffffff", fontSize: 14, lineHeight: 20 },
  textBot: { color: "#18181b", fontSize: 14, lineHeight: 21 },
  inlineCode: {
    fontFamily: Platform.OS === "ios" ? "Courier" : "monospace",
    fontSize: 12,
    backgroundColor: "#f4f4f5",
    color: "#3f3f46",
  },
  typingRow: { flexDirection: "row", alignItems: "center", gap: 8 },
  typingText: { fontSize: 13, color: "#71717a" },

  traceBlock: {
    marginTop: 10,
    paddingTop: 8,
    borderTopWidth: 1,
    borderColor: "#f4f4f5",
  },
  traceToggle: {
    flexDirection: "row",
    justifyContent: "space-between",
    alignItems: "center",
    gap: 12,
  },
  traceSummary: { fontSize: 11, color: "#71717a", fontWeight: "500" },
  traceAction: { fontSize: 11, color: "#ea580c", fontWeight: "600" },
  traceList: {
    marginTop: 6,
    padding: 8,
    borderRadius: 6,
    backgroundColor: "#fafafa",
    borderWidth: 1,
    borderColor: "#f4f4f5",
    gap: 4,
  },
  traceLine: {
    fontSize: 11,
    color: "#52525b",
    fontFamily: Platform.OS === "ios" ? "Courier" : "monospace",
  },

  /* Suggestions & Composer */
  suggestWrap: {
    borderTopWidth: 1,
    borderColor: "#ecece8",
    backgroundColor: "#ffffff",
  },
  suggestContent: { paddingHorizontal: 12, paddingVertical: 8, gap: 8 },
  suggestChip: {
    paddingHorizontal: 10,
    paddingVertical: 6,
    borderRadius: 6,
    borderWidth: 1,
    borderColor: "#e4e4e7",
    backgroundColor: "#fafafa",
  },
  suggestText: { fontSize: 12, color: "#3f3f46", fontWeight: "500" },

  composer: {
    flexDirection: "row",
    alignItems: "center",
    gap: 8,
    padding: 12,
    backgroundColor: "#ffffff",
    borderTopWidth: 1,
    borderColor: "#e4e4e7",
  },
  composerInput: {
    flex: 1,
    borderWidth: 1,
    borderColor: "#d4d4d8",
    borderRadius: 8,
    paddingHorizontal: 12,
    paddingVertical: 10,
    backgroundColor: "#ffffff",
    color: "#18181b",
    fontSize: 14,
  },
  sendBtn: {
    backgroundColor: "#ea580c",
    paddingHorizontal: 16,
    paddingVertical: 10,
    borderRadius: 8,
  },
  sendBtnText: { color: "#ffffff", fontWeight: "600", fontSize: 14 },

  /* Cart & Orders Cards */
  card: {
    backgroundColor: "#ffffff",
    borderWidth: 1,
    borderColor: "#e4e4e7",
    borderRadius: 10,
    padding: 12,
    marginBottom: 10,
  },
  cardTop: { flexDirection: "row", justifyContent: "space-between", alignItems: "flex-start" },
  cardTitle: { fontSize: 14, fontWeight: "600", color: "#18181b" },
  cardMeta: { fontSize: 12, color: "#71717a", marginTop: 3 },
  cardPrice: { fontSize: 14, fontWeight: "600", color: "#18181b" },

  qtyRow: {
    flexDirection: "row",
    justifyContent: "space-between",
    alignItems: "center",
    marginTop: 10,
  },
  stepper: {
    flexDirection: "row",
    alignItems: "center",
    borderWidth: 1,
    borderColor: "#d4d4d8",
    borderRadius: 6,
  },
  stepBtn: { width: 28, height: 26, alignItems: "center", justifyContent: "center" },
  stepBtnText: { fontSize: 15, fontWeight: "600", color: "#18181b" },
  stepVal: { minWidth: 24, textAlign: "center", fontSize: 13, fontWeight: "600", color: "#18181b" },
  removeLink: { fontSize: 12, color: "#71717a" },

  billBox: {
    backgroundColor: "#fafafa",
    borderWidth: 1,
    borderColor: "#e4e4e7",
    borderRadius: 10,
    padding: 12,
    marginVertical: 8,
  },
  billRow: { flexDirection: "row", justifyContent: "space-between", marginBottom: 6 },
  billLabel: { fontSize: 13, color: "#71717a" },
  billVal: { fontSize: 13, fontWeight: "500", color: "#18181b" },
  billTotalRow: {
    marginTop: 4,
    marginBottom: 0,
    paddingTop: 8,
    borderTopWidth: 1,
    borderColor: "#e4e4e7",
  },
  billTotalLabel: { fontSize: 14, fontWeight: "600", color: "#18181b" },
  billTotalVal: { fontSize: 15, fontWeight: "700", color: "#18181b" },
  noticeAmber: { fontSize: 12, color: "#b45309", marginTop: 8, lineHeight: 17 },

  progressWrap: { marginTop: 10 },
  progressTrack: { flexDirection: "row", gap: 4, marginBottom: 5 },
  progressSeg: { flex: 1, height: 4, borderRadius: 2 },
  progressSegDone: { backgroundColor: "#15803d" },
  progressSegIdle: { backgroundColor: "#e4e4e7" },
  progressLabel: { fontSize: 12, fontWeight: "500", color: "#3f3f46" },

  cancelledStrip: {
    marginTop: 10,
    paddingVertical: 5,
    paddingHorizontal: 8,
    backgroundColor: "#fef2f2",
    borderRadius: 6,
    alignSelf: "flex-start",
  },
  cancelledText: { fontSize: 12, fontWeight: "600", color: "#991b1b" },

  cancelBtn: {
    marginTop: 10,
    paddingVertical: 7,
    borderRadius: 6,
    borderWidth: 1,
    borderColor: "#fecaca",
    alignItems: "center",
  },
  cancelBtnText: { fontSize: 12, fontWeight: "600", color: "#b91c1c" },

  emptyState: { alignItems: "center", paddingTop: 44, paddingHorizontal: 16 },
  emptyTitle: { fontSize: 14, fontWeight: "600", color: "#3f3f46" },
  emptyCopy: { fontSize: 12, color: "#71717a", textAlign: "center", marginTop: 5, lineHeight: 18 },
});