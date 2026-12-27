package com.twiggy.genie.controller;

import com.twiggy.genie.model.UserEntity;
import com.twiggy.genie.service.AgentService;
import com.twiggy.genie.service.AuthService;
import com.twiggy.genie.service.CommerceService;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.*;
import java.util.concurrent.CompletableFuture;

@RestController
public class ApiController {
    private final AuthService auth;
    private final CommerceService commerce;
    private final AgentService agent;

    public ApiController(AuthService auth, CommerceService commerce, AgentService agent) {
        this.auth = auth;
        this.commerce = commerce;
        this.agent = agent;
    }

    private UserEntity requireUser(String header) {
        return auth.fromAuthHeader(header)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid or missing Bearer token."));
    }

    @GetMapping("/health")
    public Map<String, String> health() {
        return Map.of("status", "ok", "service", "twiggy-genie-spring");
    }

    // Required automated eval contract
    public record EvalTokenReq(String diet, List<String> allergens, String city, Integer budget) {}
    @PostMapping("/api/eval/token")
    public Map<String, Object> evalToken(@RequestBody EvalTokenReq req) {
        String id = UUID.randomUUID().toString().substring(0, 8);
        UserEntity u = auth.createUser(
                "eval_" + id + "@twiggy.eval", UUID.randomUUID().toString(), "Eval User",
                "Eval Address", req.city() != null ? req.city() : "Hyderabad",
                req.diet() != null ? req.diet() : "veg", req.allergens(),
                req.budget() != null ? req.budget() : 500
        );
        return Map.of("token", u.token, "user", auth.toPublicUser(u));
    }

    // Auth & Profile (M1)
    public record SignupReq(String email, String password, String name, String address, String city, String diet, List<String> allergens, Integer budget) {}
    @PostMapping("/api/auth/signup")
    public Map<String, Object> signup(@RequestBody SignupReq req) {
        try {
            UserEntity u = auth.createUser(req.email(), req.password(), req.name(), req.address(),
                    req.city(), req.diet(), req.allergens(), req.budget() != null ? req.budget() : 500);
            return Map.of("token", u.token, "user", auth.toPublicUser(u));
        } catch (Exception e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Email already registered.");
        }
    }

    public record LoginReq(String email, String password) {}
    @PostMapping("/api/auth/login")
    public Map<String, Object> login(@RequestBody LoginReq req) {
        UserEntity u = auth.login(req.email(), req.password())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid credentials."));
        return Map.of("token", u.token, "user", auth.toPublicUser(u));
    }

    @GetMapping("/api/profile")
    public Map<String, Object> profile(@RequestHeader(value = "Authorization", defaultValue = "") String header) {
        return auth.toPublicUser(requireUser(header));
    }

    public record ProfileUpdateReq(String address, String city, String diet, List<String> allergens, Integer budget) {}
    @PutMapping("/api/profile")
    public Map<String, Object> updateProfile(@RequestBody ProfileUpdateReq req,
                                             @RequestHeader(value = "Authorization", defaultValue = "") String header) {
        UserEntity updated = auth.updateProfile(requireUser(header), req.address(), req.city(), req.diet(), req.allergens(), req.budget());
        return auth.toPublicUser(updated);
    }

    // Commerce API (M2)
    @GetMapping("/api/restaurants")
    public List<Map<String, Object>> restaurants(
            @RequestParam(required = false) String city,
            @RequestParam(required = false) String cuisine,
            @RequestParam(required = false) Double min_rating,
            @RequestParam(required = false) Integer max_eta_min,
            @RequestParam(required = false) Boolean veg_only,
            @RequestParam(required = false) Double max_price,
            @RequestParam(required = false) String query,
            @RequestParam(required = false) Boolean only_open) {
        return commerce.searchRestaurants(city, cuisine, min_rating, max_eta_min, veg_only, max_price, query, only_open);
    }

    @GetMapping("/api/restaurants/{id}/menu")
    public Map<String, Object> menu(@PathVariable String id,
                                    @RequestParam(required = false) String diet,
                                    @RequestParam(required = false) Double max_price,
                                    @RequestParam(required = false) String spice_level,
                                    @RequestParam(required = false) String search) {
        return commerce.getMenu(id, diet, max_price, spice_level, search);
    }

    @GetMapping("/api/cart")
    public Map<String, Object> viewCart(@RequestHeader(value = "Authorization", defaultValue = "") String header) {
        return commerce.viewCart(requireUser(header));
    }

    public record CartAddReq(String dish_id, Integer qty) {}
    @PostMapping("/api/cart/items")
    public Map<String, Object> addCart(@RequestBody CartAddReq req,
                                       @RequestHeader(value = "Authorization", defaultValue = "") String header) {
        Map<String, Object> res = commerce.addToCart(requireUser(header), req.dish_id(), req.qty() == null ? 1 : req.qty());
        if (res.containsKey("error")) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, (String) res.get("error"));
        return res;
    }

    public record CartUpdateReq(Integer qty) {}
    @PatchMapping("/api/cart/items/{dishId}")
    public Map<String, Object> updateCart(@PathVariable String dishId, @RequestBody CartUpdateReq req,
                                          @RequestHeader(value = "Authorization", defaultValue = "") String header) {
        return commerce.updateCartItem(requireUser(header), dishId, req.qty() == null ? 0 : req.qty());
    }

    @PostMapping("/api/orders/preview")
    public Map<String, Object> preview(@RequestHeader(value = "Authorization", defaultValue = "") String header) {
        Map<String, Object> res = commerce.previewOrder(requireUser(header));
        if (res.containsKey("error")) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, (String) res.get("error"));
        return res;
    }

    public record PlaceReq(String confirmation_id, Boolean confirm_high_value) {}
    @PostMapping("/api/orders")
    public Map<String, Object> place(@RequestBody PlaceReq req,
                                     @RequestHeader(value = "Authorization", defaultValue = "") String header) {
        Map<String, Object> res = commerce.placeOrder(requireUser(header), req.confirmation_id(), Boolean.TRUE.equals(req.confirm_high_value()));
        if (res.containsKey("error")) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, (String) res.get("error"));
        return res;
    }

    @GetMapping("/api/orders")
    public List<Map<String, Object>> orders(@RequestHeader(value = "Authorization", defaultValue = "") String header) {
        return commerce.listOrders(requireUser(header));
    }

    @GetMapping("/api/orders/{id}")
    public Map<String, Object> track(@PathVariable String id,
                                     @RequestHeader(value = "Authorization", defaultValue = "") String header) {
        return commerce.trackOrder(requireUser(header), id);
    }

    @PostMapping("/api/orders/{id}/cancel")
    public Map<String, Object> cancel(@PathVariable String id,
                                      @RequestHeader(value = "Authorization", defaultValue = "") String header) {
        return commerce.cancelOrder(requireUser(header), id);
    }

    // Genie Agent Chat (M4 + G1 SSE Stream)
    public record ChatReq(String message) {}
    @PostMapping("/api/chat")
    public Map<String, Object> chat(@RequestBody ChatReq req,
                                    @RequestHeader(value = "Authorization", defaultValue = "") String header) {
        return agent.runTurn(requireUser(header), req.message(), true);
    }

    @SuppressWarnings("unchecked")
    @PostMapping(value = "/api/chat/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter chatStream(@RequestBody ChatReq req,
                                 @RequestHeader(value = "Authorization", defaultValue = "") String header) {
        UserEntity user = requireUser(header);
        SseEmitter emitter = new SseEmitter(60_000L);
        CompletableFuture.runAsync(() -> {
            try {
                Map<String, Object> res = agent.runTurn(user, req.message(), true);
                List<Map<String, Object>> tools = (List<Map<String, Object>>) res.getOrDefault("tool_calls", List.of());
                for (Map<String, Object> tc : tools) {
                    emitter.send(SseEmitter.event().name("tool").data(tc));
                }
                emitter.send(SseEmitter.event().name("reply").data(res));
                emitter.complete();
            } catch (Exception e) {
                emitter.completeWithError(e);
            }
        });
        return emitter;
    }
}
