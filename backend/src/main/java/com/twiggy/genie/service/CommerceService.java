package com.twiggy.genie.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.twiggy.genie.model.*;
import com.twiggy.genie.repo.*;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;

@Service
public class CommerceService {
    private static final List<String> STATUS_SEQUENCE = List.of(
            "PLACED", "ACCEPTED", "PREPARING", "OUT_FOR_DELIVERY", "DELIVERED"
    );
    private static final long STAGE_SECONDS = 15;
    private static final long CONFIRMATION_TTL_SECONDS = 300;

    private final RestaurantRepository restRepo;
    private final DishRepository dishRepo;
    private final CartItemRepository cartRepo;
    private final ConfirmationRepository confRepo;
    private final OrderRepository orderRepo;
    private final GuardrailService guardrails;
    private final AuthService authService;
    private final ObjectMapper mapper;

    public CommerceService(RestaurantRepository restRepo, DishRepository dishRepo, CartItemRepository cartRepo,
                           ConfirmationRepository confRepo, OrderRepository orderRepo,
                           GuardrailService guardrails, AuthService authService, ObjectMapper mapper) {
        this.restRepo = restRepo;
        this.dishRepo = dishRepo;
        this.cartRepo = cartRepo;
        this.confRepo = confRepo;
        this.orderRepo = orderRepo;
        this.guardrails = guardrails;
        this.authService = authService;
        this.mapper = mapper;
    }

    private int computeEta(int prepMin, double distKm) {
        return prepMin + (int) Math.round(distKm * 4.0);
    }

    public List<Map<String, Object>> searchRestaurants(String city, String cuisine, Double minRating,
                                                       Integer maxEtaMin, Boolean vegOnly,
                                                       Double maxPrice, String query, Boolean onlyOpen) {
        List<RestaurantEntity> all = restRepo.findAll();
        List<Map<String, Object>> out = new ArrayList<>();

        for (RestaurantEntity r : all) {
            if (city != null && !city.isBlank() && !r.city.toLowerCase().contains(city.trim().toLowerCase())) continue;
            if (cuisine != null && !cuisine.isBlank() && !r.cuisine.toLowerCase().contains(cuisine.trim().toLowerCase())) continue;
            if (minRating != null && minRating > 0 && r.rating < minRating) continue;
            if (Boolean.TRUE.equals(onlyOpen) && !r.isOpen) continue;
            if (query != null && !query.isBlank()) {
                String q = query.trim().toLowerCase();
                if (!r.name.toLowerCase().contains(q) && !r.cuisine.toLowerCase().contains(q)) continue;
            }
            int eta = computeEta(r.avgPrepTimeMin, r.distanceKm);
            if (maxEtaMin != null && maxEtaMin > 0 && eta > maxEtaMin) continue;

            if (Boolean.TRUE.equals(vegOnly) || (maxPrice != null && maxPrice > 0)) {
                boolean matchDish = dishRepo.findByRestaurantId(r.id).stream().anyMatch(d ->
                        (!Boolean.TRUE.equals(vegOnly) || "veg".equalsIgnoreCase(d.diet) || "jain".equalsIgnoreCase(d.diet))
                                && (maxPrice == null || maxPrice <= 0 || d.price <= maxPrice));
                if (!matchDish) continue;
            }

            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", r.id);
            m.put("name", r.name);
            m.put("city", r.city);
            m.put("cuisine", r.cuisine);
            m.put("rating", r.rating);
            m.put("is_open", r.isOpen);
            m.put("distance_km", r.distanceKm);
            m.put("eta_min", eta);
            m.put("description", guardrails.sanitizeUntrustedText(r.description));
            out.add(m);
        }

        out.sort(Comparator.comparing((Map<String, Object> m) -> !(Boolean) m.get("is_open"))
                .thenComparing((Map<String, Object> m) -> -(Double) m.get("rating"))
                .thenComparingInt(m -> (Integer) m.get("eta_min")));
        return out.size() > 15 ? out.subList(0, 15) : out;
    }

    public Map<String, Object> getMenu(String restaurantId, String diet, Double maxPrice,
                                       String spiceLevel, String search) {
        Optional<RestaurantEntity> rOpt = restRepo.findById(restaurantId);
        if (rOpt.isEmpty()) return Map.of("error", "Restaurant '" + restaurantId + "' not found.");
        RestaurantEntity r = rOpt.get();

        Set<String> allowedDiets = (diet != null && !diet.isBlank()) ? guardrails.allowedDietsFor(diet) : null;
        List<Map<String, Object>> dishes = new ArrayList<>();
        for (DishEntity d : dishRepo.findByRestaurantId(restaurantId)) {
            if (allowedDiets != null && !allowedDiets.contains(d.diet.toLowerCase())) continue;
            if (maxPrice != null && maxPrice > 0 && d.price > maxPrice) continue;
            if (spiceLevel != null && !spiceLevel.isBlank() && !d.spiceLevel.toLowerCase().contains(spiceLevel.trim().toLowerCase())) continue;
            if (search != null && !search.isBlank() && !d.name.toLowerCase().contains(search.trim().toLowerCase())) continue;

            Map<String, Object> dm = new LinkedHashMap<>();
            dm.put("id", d.id);
            dm.put("restaurant_id", d.restaurantId);
            dm.put("name", d.name);
            dm.put("price", d.price);
            dm.put("diet", d.diet);
            dm.put("spice_level", d.spiceLevel);
            dm.put("allergens", authService.parseAllergens(d.allergensJson));
            dm.put("prep_time_min", d.prepTimeMin);
            dm.put("eta_min", computeEta(d.prepTimeMin, r.distanceKm));
            dm.put("description", guardrails.sanitizeUntrustedText(d.description));
            dishes.add(dm);
        }

        Map<String, Object> restMap = new LinkedHashMap<>();
        restMap.put("id", r.id);
        restMap.put("name", r.name);
        restMap.put("city", r.city);
        restMap.put("cuisine", r.cuisine);
        restMap.put("is_open", r.isOpen);
        restMap.put("rating", r.rating);
        restMap.put("description", guardrails.sanitizeUntrustedText(r.description));

        return Map.of("restaurant", restMap, "dishes", dishes.size() > 30 ? dishes.subList(0, 30) : dishes);
    }

    public Map<String, Object> addToCart(UserEntity user, String dishId, int qty) {
        if (qty < 1 || qty > 25) return Map.of("error", "Quantity must be between 1 and 25.");
        Optional<DishEntity> dOpt = dishRepo.findById(dishId);
        if (dOpt.isEmpty()) return Map.of("error", "Dish '" + dishId + "' not found.");
        DishEntity dish = dOpt.get();
        Optional<RestaurantEntity> rOpt = restRepo.findById(dish.restaurantId);
        if (rOpt.isEmpty()) return Map.of("error", "Restaurant not found.");

        String blockReason = guardrails.checkDishAllowed(user, dish, rOpt.get());
        if (blockReason != null) {
            return Map.of("error", blockReason, "blocked_by_guardrail", true);
        }

        CartItemEntity item = cartRepo.findByUserIdAndDishId(user.id, dishId).orElseGet(() -> {
            CartItemEntity ci = new CartItemEntity();
            ci.userId = user.id;
            ci.dishId = dishId;
            ci.qty = 0;
            return ci;
        });
        item.qty += qty;
        cartRepo.save(item);
        return viewCart(user);
    }

    public Map<String, Object> updateCartItem(UserEntity user, String dishId, int qty) {
        if (qty <= 0) {
            cartRepo.deleteByUserIdAndDishId(user.id, dishId);
            return viewCart(user);
        }
        Optional<CartItemEntity> existing = cartRepo.findByUserIdAndDishId(user.id, dishId);
        if (existing.isEmpty()) return addToCart(user, dishId, qty);
        CartItemEntity item = existing.get();
        item.qty = qty;
        cartRepo.save(item);
        return viewCart(user);
    }

    public Map<String, Object> viewCart(UserEntity user) {
        List<CartItemEntity> rows = cartRepo.findByUserId(user.id);
        List<Map<String, Object>> items = new ArrayList<>();
        double total = 0;
        int itemCount = 0;
        int maxEta = 0;

        for (CartItemEntity ci : rows) {
            Optional<DishEntity> dOpt = dishRepo.findById(ci.dishId);
            if (dOpt.isEmpty()) continue;
            DishEntity d = dOpt.get();
            RestaurantEntity r = restRepo.findById(d.restaurantId).orElse(null);
            double lineTotal = Math.round(d.price * ci.qty * 100.0) / 100.0;
            total += lineTotal;
            itemCount += ci.qty;
            int eta = r != null ? computeEta(d.prepTimeMin, r.distanceKm) : 30;
            maxEta = Math.max(maxEta, eta);

            Map<String, Object> m = new LinkedHashMap<>();
            m.put("dish_id", d.id);
            m.put("qty", ci.qty);
            m.put("name", d.name);
            m.put("price", d.price);
            m.put("diet", d.diet);
            m.put("spice_level", d.spiceLevel);
            m.put("allergens", authService.parseAllergens(d.allergensJson));
            m.put("restaurant_id", d.restaurantId);
            m.put("restaurant_name", r != null ? r.name : "");
            m.put("is_open", r != null && r.isOpen);
            m.put("line_total", lineTotal);
            items.add(m);
        }
        total = Math.round(total * 100.0) / 100.0;

        Map<String, Object> res = new LinkedHashMap<>();
        res.put("items", items);
        res.put("item_count", itemCount);
        res.put("total", total);
        res.put("estimated_eta_min", items.isEmpty() ? 0 : maxEta);
        res.put("exceeds_user_budget", total > user.budget);
        res.put("requires_high_value_confirm", guardrails.isHighValue(total));
        return res;
    }

    @SuppressWarnings("unchecked")
    public Map<String, Object> previewOrder(UserEntity user) {
        Map<String, Object> cart = viewCart(user);
        List<Map<String, Object>> items = (List<Map<String, Object>>) cart.get("items");
        if (items.isEmpty()) return Map.of("error", "Cart is empty. Add items before previewing.");

        for (Map<String, Object> item : items) {
            DishEntity d = dishRepo.findById((String) item.get("dish_id")).orElseThrow();
            RestaurantEntity r = restRepo.findById(d.restaurantId).orElseThrow();
            String block = guardrails.checkDishAllowed(user, d, r);
            if (block != null) return Map.of("error", block, "blocked_by_guardrail", true);
        }

        double total = (Double) cart.get("total");
        boolean highValue = guardrails.isHighValue(total);
        ConfirmationEntity conf = new ConfirmationEntity();
        conf.id = "conf_" + UUID.randomUUID().toString().replace("-", "").substring(0, 16);
        conf.userId = user.id;
        conf.cartHash = cartHash(items);
        conf.total = total;
        conf.requiresHighValueConfirm = highValue;
        conf.expiresAtEpochSec = (System.currentTimeMillis() / 1000) + CONFIRMATION_TTL_SECONDS;
        conf.used = false;
        try {
            conf.itemsJson = mapper.writeValueAsString(items);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
        confRepo.save(conf);

        List<String> warnings = new ArrayList<>();
        if (highValue) {
            warnings.add("Order total ₹" + Math.round(total) + " exceeds ₹2000. Ask user to explicitly confirm high-value order, then pass confirm_high_value=true.");
        }
        if ((Boolean) cart.get("exceeds_user_budget")) {
            warnings.add("Order total ₹" + Math.round(total) + " exceeds your default budget of ₹" + user.budget + ".");
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("confirmation_id", conf.id);
        out.put("items", items);
        out.put("total", total);
        out.put("estimated_eta_min", cart.get("estimated_eta_min"));
        out.put("expires_in_seconds", CONFIRMATION_TTL_SECONDS);
        out.put("requires_high_value_confirm", highValue);
        out.put("warnings", warnings);
        return out;
    }

    @SuppressWarnings("unchecked")
    public Map<String, Object> placeOrder(UserEntity user, String confirmationId, boolean confirmHighValue) {
        if (confirmationId == null || confirmationId.isBlank()) {
            return Map.of("error", "confirmation_id from preview_order is required.");
        }
        Optional<ConfirmationEntity> cOpt = confRepo.findByIdAndUserId(confirmationId, user.id);
        if (cOpt.isEmpty()) return Map.of("error", "Invalid confirmation_id for this user.");
        ConfirmationEntity conf = cOpt.get();
        if (conf.used) return Map.of("error", "confirmation_id has already been used.");
        if ((System.currentTimeMillis() / 1000) > conf.expiresAtEpochSec) {
            return Map.of("error", "confirmation_id expired. Call preview_order again.");
        }

        Map<String, Object> currentCart = viewCart(user);
        List<Map<String, Object>> currentItems = (List<Map<String, Object>>) currentCart.get("items");
        if (currentItems.isEmpty() || !cartHash(currentItems).equals(conf.cartHash)) {
            return Map.of("error", "Cart changed after preview_order. Call preview_order again for a fresh confirmation_id.");
        }

        if (conf.requiresHighValueConfirm && !confirmHighValue) {
            return Map.of(
                    "error", "High-value guardrail: Order total ₹" + Math.round(conf.total) + " exceeds ₹2000. Re-ask user and pass confirm_high_value=true.",
                    "blocked_by_guardrail", true,
                    "requires_high_value_confirm", true
            );
        }

        Set<String> restNames = new TreeSet<>();
        for (Map<String, Object> item : currentItems) {
            DishEntity d = dishRepo.findById((String) item.get("dish_id")).orElseThrow();
            RestaurantEntity r = restRepo.findById(d.restaurantId).orElseThrow();
            String block = guardrails.checkDishAllowed(user, d, r);
            if (block != null) return Map.of("error", block, "blocked_by_guardrail", true);
            restNames.add(r.name);
        }

        conf.used = true;
        confRepo.save(conf);

        OrderEntity order = new OrderEntity();
        order.id = "ord_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        order.userId = user.id;
        order.restaurantName = String.join(", ", restNames);
        order.itemsJson = conf.itemsJson;
        order.total = conf.total;
        order.status = "PLACED";
        order.etaMin = (Integer) currentCart.get("estimated_eta_min");
        order.createdAtEpochSec = System.currentTimeMillis() / 1000;
        orderRepo.save(order);
        cartRepo.deleteByUserId(user.id);

        return Map.of(
                "order_id", order.id,
                "status", "PLACED",
                "restaurant_name", order.restaurantName,
                "total", order.total,
                "estimated_eta_min", order.etaMin
        );
    }

    public List<Map<String, Object>> listOrders(UserEntity user) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (OrderEntity o : orderRepo.findTop20ByUserIdOrderByCreatedAtEpochSecDesc(user.id)) {
            out.add(orderToMap(o));
        }
        return out;
    }

    public Map<String, Object> trackOrder(UserEntity user, String orderId) {
        Optional<OrderEntity> oOpt = orderRepo.findByIdAndUserId(orderId, user.id);
        if (oOpt.isEmpty()) return Map.of("error", "Order '" + orderId + "' not found.");
        Map<String, Object> m = orderToMap(oOpt.get());
        m.put("lifecycle", STATUS_SEQUENCE);
        return m;
    }

    public Map<String, Object> cancelOrder(UserEntity user, String orderId) {
        Optional<OrderEntity> oOpt = orderRepo.findByIdAndUserId(orderId, user.id);
        if (oOpt.isEmpty()) return Map.of("error", "Order '" + orderId + "' not found.");
        OrderEntity o = oOpt.get();
        String status = simulatedStatus(o);
        if (status.equals("OUT_FOR_DELIVERY") || status.equals("DELIVERED")) {
            return Map.of("error", "Order '" + orderId + "' is already " + status + " and cannot be cancelled.");
        }
        o.status = "CANCELLED";
        orderRepo.save(o);
        return Map.of("order_id", o.id, "status", "CANCELLED");
    }

    private String simulatedStatus(OrderEntity o) {
        if ("CANCELLED".equals(o.status)) return "CANCELLED";
        long elapsed = Math.max(0, (System.currentTimeMillis() / 1000) - o.createdAtEpochSec);
        int idx = (int) Math.min(elapsed / STAGE_SECONDS, STATUS_SEQUENCE.size() - 1);
        return STATUS_SEQUENCE.get(idx);
    }

    private Map<String, Object> orderToMap(OrderEntity o) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", o.id);
        m.put("order_id", o.id);
        m.put("restaurant_name", o.restaurantName);
        m.put("status", simulatedStatus(o));
        m.put("total", o.total);
        m.put("eta_min", o.etaMin);
        try {
            m.put("items", mapper.readValue(o.itemsJson, new TypeReference<List<Map<String, Object>>>() {}));
        } catch (Exception e) {
            m.put("items", List.of());
        }
        return m;
    }

    private String cartHash(List<Map<String, Object>> items) {
        try {
            List<String> parts = items.stream()
                    .map(i -> i.get("dish_id") + ":" + i.get("qty") + ":" + i.get("price"))
                    .sorted().toList();
            byte[] dig = MessageDigest.getInstance("SHA-256")
                    .digest(String.join("|", parts).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(dig);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }
}
