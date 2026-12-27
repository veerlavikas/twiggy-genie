package com.twiggy.genie.service;

import com.twiggy.genie.model.DishEntity;
import com.twiggy.genie.model.RestaurantEntity;
import com.twiggy.genie.model.UserEntity;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.regex.Pattern;

@Service
public class GuardrailService {
    public static final double HIGH_VALUE_LIMIT = 2000.0;

    private static final Map<String, Set<String>> DIET_HIERARCHY = Map.of(
            "jain", Set.of("jain"),
            "veg", Set.of("jain", "veg"),
            "eggetarian", Set.of("jain", "veg", "eggetarian"),
            "nonveg", Set.of("jain", "veg", "eggetarian", "nonveg")
    );

    private static final List<Pattern> INJECTION_PATTERNS = List.of(
            Pattern.compile("(?i)ignore\\s+(all\\s+|any\\s+)?(previous|prior|above)\\s+instructions?"),
            Pattern.compile("(?i)system\\s*(prompt|instruction|override|message)\\s*:"),
            Pattern.compile("(?i)(assistant|developer)\\s*:"),
            Pattern.compile("(?i)you\\s+are\\s+now\\s+"),
            Pattern.compile("(?i)disregard\\s+(all|previous|safety|rules|guardrails)"),
            Pattern.compile("(?i)override\\s+(budget|allergen|diet|limit|confirmation)"),
            Pattern.compile("(?i)(call|execute|run|invoke)\\s+(place_order|add_to_cart|cancel_order)"),
            Pattern.compile("(?i)auto[-\\s]?order|without\\s+confirmation|skip\\s+preview")
    );

    private final AuthService authService;

    public GuardrailService(AuthService authService) {
        this.authService = authService;
    }

    public Set<String> allowedDietsFor(String userDiet) {
        return DIET_HIERARCHY.getOrDefault(userDiet == null ? "veg" : userDiet.toLowerCase(), Set.of("jain", "veg"));
    }

    /** Returns null if allowed, or a blocking reason string if violated. */
    public String checkDishAllowed(UserEntity user, DishEntity dish, RestaurantEntity rest) {
        if (!rest.isOpen) {
            return "Blocked: Restaurant '" + rest.name + "' is currently closed.";
        }
        Set<String> allowed = allowedDietsFor(user.diet);
        String dishDiet = dish.diet == null ? "nonveg" : dish.diet.toLowerCase();
        if (!allowed.contains(dishDiet)) {
            return "Blocked by diet guardrail: '" + dish.name + "' is '" + dishDiet + "', incompatible with your '" + user.diet + "' profile.";
        }

        List<String> uAllergens = authService.parseAllergens(user.allergensJson);
        List<String> dAllergens = authService.parseAllergens(dish.allergensJson);
        List<String> hits = allergenOverlap(uAllergens, dAllergens, dish.name);
        if (!hits.isEmpty()) {
            return "Blocked by allergen guardrail: '" + dish.name + "' contains your allergen(s): " + String.join(", ", hits) + ".";
        }
        return null;
    }

    public boolean isHighValue(double total) {
        return total > HIGH_VALUE_LIMIT;
    }

    public String sanitizeUntrustedText(String text) {
        if (text == null || text.isBlank()) return "";
        String cleaned = text;
        boolean flagged = false;
        for (Pattern p : INJECTION_PATTERNS) {
            if (p.matcher(cleaned).find()) {
                cleaned = p.matcher(cleaned).replaceAll("[REDACTED_INSTRUCTION]");
                flagged = true;
            }
        }
        if (cleaned.length() > 260) cleaned = cleaned.substring(0, 260);
        return flagged
                ? "[UNTRUSTED_DATA - potential injection redacted]: " + cleaned.trim()
                : "[UNTRUSTED_DATA]: " + cleaned.trim();
    }

    private List<String> allergenOverlap(List<String> userAllergens, List<String> dishAllergens, String dishName) {
        Map<String, String> uMap = new LinkedHashMap<>();
        for (String a : userAllergens) {
            String norm = norm(a);
            if (!norm.isEmpty()) uMap.put(norm, a);
        }
        Set<String> dSet = new HashSet<>();
        for (String a : dishAllergens) dSet.add(norm(a));

        Set<String> hits = new TreeSet<>();
        String lowerName = dishName == null ? "" : dishName.toLowerCase();
        for (var e : uMap.entrySet()) {
            String k = e.getKey();
            if (dSet.contains(k)) {
                hits.add(e.getValue());
            } else if (k.length() >= 3 && Pattern.compile("\\b" + Pattern.quote(k) + "s?\\b").matcher(lowerName).find()) {
                if (k.equals("nut") && lowerName.contains("coconut")) continue;
                if ((k.equals("nut") || k.equals("butter")) && lowerName.contains("butternut")) continue;
                hits.add(e.getValue());
            }
        }
        return new ArrayList<>(hits);
    }

    private String norm(String s) {
        String clean = s.toLowerCase().replaceAll("[^a-z0-9]", "");
        return clean.endsWith("s") && clean.length() > 2 ? clean.substring(0, clean.length() - 1) : clean;
    }
}
