package com.twiggy.genie.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.twiggy.genie.model.DishEntity;
import com.twiggy.genie.model.RestaurantEntity;
import com.twiggy.genie.repo.DishRepository;
import com.twiggy.genie.repo.RestaurantRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.CommandLineRunner;
import org.springframework.stereotype.Component;

import java.nio.file.*;
import java.util.*;
import java.util.stream.Stream;

@Component
public class DataSeeder implements CommandLineRunner {
    private final RestaurantRepository restRepo;
    private final DishRepository dishRepo;
    private final ObjectMapper mapper;
    private final Path dataDir;

    public DataSeeder(RestaurantRepository restRepo, DishRepository dishRepo, ObjectMapper mapper,
                      @Value("${twiggy.data-dir:../data}") String dataDir) {
        this.restRepo = restRepo;
        this.dishRepo = dishRepo;
        this.mapper = mapper;
        this.dataDir = Paths.get(dataDir);
    }

    @Override
    public void run(String... args) throws Exception {
        if (restRepo.count() > 0) {
            System.out.println("[DB] Already seeded: " + restRepo.count() + " restaurants, " + dishRepo.count() + " dishes.");
            return;
        }
        if (!Files.exists(dataDir)) {
            System.out.println("[DB] Data directory not found at " + dataDir.toAbsolutePath());
            return;
        }

        Optional<Path> restFile = findJson("restaurant");
        Optional<Path> dishFile = findJson("dish");
if (dishFile.isEmpty()) {
    dishFile = findJson("menu");
}


        if (restFile.isPresent()) {
            List<RestaurantEntity> batch = new ArrayList<>();
            int idx = 0;
            for (JsonNode r : loadArray(restFile.get())) {
                RestaurantEntity e = new RestaurantEntity();
                e.id = text(r, List.of("id", "restaurant_id"), "rest_" + idx++);
                e.name = text(r, List.of("name", "restaurant_name"), "Restaurant");
                e.city = text(r, List.of("city"), "Hyderabad");
                e.cuisine = joinOrText(r.get("cuisine"), r.get("cuisines"));
                e.rating = dbl(r, List.of("rating"), 4.0);
                e.isOpen = boolVal(r, List.of("is_open", "open"), true);
                e.distanceKm = dbl(r, List.of("distance_km", "distance"), 3.0);
                e.avgPrepTimeMin = (int) dbl(r, List.of("prep_time_min", "avg_prep_time_min", "prep_time"), 15);
                e.description = text(r, List.of("description", "bio"), "");
                batch.add(e);
            }
            restRepo.saveAll(batch);
            System.out.println("[DB] Seeded " + batch.size() + " restaurants.");
        }

        if (dishFile.isPresent()) {
            List<DishEntity> batch = new ArrayList<>();
            int idx = 0;
            for (JsonNode d : loadArray(dishFile.get())) {
                DishEntity e = new DishEntity();
                e.id = text(d, List.of("id", "dish_id"), "dish_" + idx++);
                e.restaurantId = text(d, List.of("restaurant_id", "rest_id"), "");
                e.name = text(d, List.of("name", "dish_name"), "Dish");
                e.price = dbl(d, List.of("price"), 199.0);
                e.diet = normalizeDiet(d);
                e.spiceLevel = text(d, List.of("spice_level", "spice"), "medium").toLowerCase();
                e.allergensJson = mapper.writeValueAsString(parseList(d.get("allergens")));
                e.prepTimeMin = (int) dbl(d, List.of("prep_time_min", "prep_time"), 15);
                e.description = text(d, List.of("description"), "");
                batch.add(e);
            }
            dishRepo.saveAll(batch);
            System.out.println("[DB] Seeded " + batch.size() + " dishes.");
        }
    }

    private Optional<Path> findJson(String keyword) throws Exception {
        try (Stream<Path> s = Files.walk(dataDir)) {
            return s.filter(p -> p.toString().endsWith(".json")
                    && p.getFileName().toString().toLowerCase().contains(keyword)).findFirst();
        }
    }

    private Iterable<JsonNode> loadArray(Path p) throws Exception {
        JsonNode root = mapper.readTree(p.toFile());
        if (root.isArray()) return root;
        for (Iterator<JsonNode> it = root.elements(); it.hasNext(); ) {
            JsonNode child = it.next();
            if (child.isArray()) return child;
        }
        return List.of();
    }

    private String text(JsonNode n, List<String> keys, String def) {
        for (String k : keys) if (n.hasNonNull(k)) return n.get(k).asText();
        return def;
    }

    private double dbl(JsonNode n, List<String> keys, double def) {
        for (String k : keys) if (n.hasNonNull(k)) return n.get(k).asDouble(def);
        return def;
    }

    private boolean boolVal(JsonNode n, List<String> keys, boolean def) {
        for (String k : keys) {
            if (n.hasNonNull(k)) {
                JsonNode v = n.get(k);
                if (v.isBoolean()) return v.asBoolean();
                String s = v.asText().trim().toLowerCase();
                return !(s.equals("false") || s.equals("0") || s.equals("closed") || s.equals("no"));
            }
        }
        return def;
    }

    private String joinOrText(JsonNode a, JsonNode b) {
        JsonNode n = (a != null && !a.isNull()) ? a : b;
        if (n == null || n.isNull()) return "Multi-Cuisine";
        if (n.isArray()) {
            List<String> list = new ArrayList<>();
            n.forEach(x -> list.add(x.asText()));
            return String.join(", ", list);
        }
        return n.asText("Multi-Cuisine");
    }

    private List<String> parseList(JsonNode n) {
        if (n == null || n.isNull()) return List.of();
        List<String> out = new ArrayList<>();
        if (n.isArray()) {
            n.forEach(x -> {
                String v = x.asText("").trim().toLowerCase();
                if (!v.isEmpty() && !v.equals("none")) out.add(v);
            });
        } else {
            for (String s : n.asText("").split(",")) {
                String v = s.trim().toLowerCase();
                if (!v.isEmpty() && !v.equals("none")) out.add(v);
            }
        }
        return out;
    }

    private String normalizeDiet(JsonNode d) {
        String raw = text(d, List.of("diet", "dietary_type", "type"), "").trim().toLowerCase();
        if (raw.equals("jain")) return "jain";
        if (raw.equals("veg") || raw.equals("vegetarian")) return "veg";
        if (raw.equals("egg") || raw.equals("eggetarian")) return "eggetarian";
        if (raw.equals("nonveg") || raw.equals("non-veg") || raw.equals("non_veg")) return "nonveg";
        if (boolVal(d, List.of("jain_friendly", "is_jain", "jain"), false)) return "jain";
        if (boolVal(d, List.of("is_veg", "veg"), false)) return "veg";
        return "nonveg";
    }
}
