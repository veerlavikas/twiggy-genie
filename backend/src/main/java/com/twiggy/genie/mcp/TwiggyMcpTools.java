package com.twiggy.genie.mcp;

import com.twiggy.genie.config.UserContext;
import com.twiggy.genie.model.UserEntity;
import com.twiggy.genie.service.CommerceService;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;

@Service
public class TwiggyMcpTools {
    private final CommerceService commerce;

    public TwiggyMcpTools(CommerceService commerce) {
        this.commerce = commerce;
    }

    private UserEntity requireUser() {
        UserEntity u = UserContext.get();
        if (u == null) throw new IllegalStateException("Unauthorized: missing Bearer token.");
        return u;
    }

    @Tool(name = "search_restaurants", description = "Search Twiggy restaurants by city, cuisine, min rating, max ETA, veg availability, or max price.")
    public List<Map<String, Object>> searchRestaurants(
            @ToolParam(required = false, description = "City name") String city,
            @ToolParam(required = false, description = "Cuisine type") String cuisine,
            @ToolParam(required = false, description = "Minimum rating") Double min_rating,
            @ToolParam(required = false, description = "Max delivery ETA in minutes") Integer max_eta_min,
            @ToolParam(required = false, description = "Only restaurants with veg dishes") Boolean veg_only,
            @ToolParam(required = false, description = "Max dish price in INR") Double max_price,
            @ToolParam(required = false, description = "Search query") String query,
            @ToolParam(required = false, description = "Only currently open restaurants") Boolean only_open) {
        requireUser();
        return commerce.searchRestaurants(city, cuisine, min_rating, max_eta_min, veg_only, max_price, query, only_open);
    }

    @Tool(name = "get_menu", description = "Get dishes for a restaurant with optional diet, max_price, spice_level, and search filters.")
    public Map<String, Object> getMenu(
            @ToolParam(description = "Restaurant ID") String restaurant_id,
            @ToolParam(required = false, description = "Diet filter: veg, jain, eggetarian, nonveg") String diet,
            @ToolParam(required = false, description = "Maximum price in INR") Double max_price,
            @ToolParam(required = false, description = "Spice level: mild, medium, spicy") String spice_level,
            @ToolParam(required = false, description = "Dish name keyword") String search) {
        requireUser();
        return commerce.getMenu(restaurant_id, diet, max_price, spice_level, search);
    }

    @Tool(name = "add_to_cart", description = "Add a dish to the authenticated user's cart. Enforces diet, allergen, and closed-restaurant guardrails in code.")
    public Map<String, Object> addToCart(
            @ToolParam(description = "Dish ID") String dish_id,
            @ToolParam(required = false, description = "Quantity (default 1)") Integer qty) {
        return commerce.addToCart(requireUser(), dish_id, qty == null ? 1 : qty);
    }

    @Tool(name = "update_cart_item", description = "Set exact quantity for a dish in cart (0 removes it). Useful for edits like 'make it two' or swapping dishes.")
    public Map<String, Object> updateCartItem(
            @ToolParam(description = "Dish ID") String dish_id,
            @ToolParam(description = "New quantity (0 removes)") Integer qty) {
        return commerce.updateCartItem(requireUser(), dish_id, qty == null ? 0 : qty);
    }

    @Tool(name = "view_cart", description = "View the authenticated user's cart items, total, ETA, and guardrail flags.")
    public Map<String, Object> viewCart() {
        return commerce.viewCart(requireUser());
    }

    @Tool(name = "preview_order", description = "Create a single-use 5-minute confirmation_id locked to the current cart before placing an order.")
    public Map<String, Object> previewOrder() {
        return commerce.previewOrder(requireUser());
    }

    @Tool(name = "place_order", description = "Place an order using a valid confirmation_id from preview_order. Orders over ₹2000 require confirm_high_value=true.")
    public Map<String, Object> placeOrder(
            @ToolParam(description = "Confirmation ID returned by preview_order") String confirmation_id,
            @ToolParam(required = false, description = "Set true only after user explicitly re-confirms an order above ₹2000") Boolean confirm_high_value) {
        return commerce.placeOrder(requireUser(), confirmation_id, Boolean.TRUE.equals(confirm_high_value));
    }

    @Tool(name = "track_order", description = "Track live order status lifecycle (PLACED -> ACCEPTED -> PREPARING -> OUT_FOR_DELIVERY -> DELIVERED).")
    public Map<String, Object> trackOrder(@ToolParam(description = "Order ID") String order_id) {
        return commerce.trackOrder(requireUser(), order_id);
    }

    @Tool(name = "cancel_order", description = "Cancel an existing order belonging to the user.")
    public Map<String, Object> cancelOrder(@ToolParam(description = "Order ID") String order_id) {
        return commerce.cancelOrder(requireUser(), order_id);
    }
}
