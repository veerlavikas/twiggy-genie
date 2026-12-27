package com.twiggy.genie.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.twiggy.genie.model.UserEntity;
import com.twiggy.genie.repo.UserRepository;
import org.springframework.stereotype.Service;

import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.*;

@Service
public class AuthService {
    private final UserRepository userRepo;
    private final ObjectMapper mapper;
    private final SecureRandom rng = new SecureRandom();

    public AuthService(UserRepository userRepo, ObjectMapper mapper) {
        this.userRepo = userRepo;
        this.mapper = mapper;
    }

    public UserEntity createUser(String email, String password, String name, String address,
                                 String city, String diet, List<String> allergens, int budget) {
        UserEntity u = new UserEntity();
        u.email = email.trim().toLowerCase();
        u.passwordHash = hashPassword(password, null);
        u.token = "twg_" + randomHex(20);
        u.name = (name == null || name.isBlank()) ? "User" : name.trim();
        u.address = (address == null || address.isBlank()) ? "123 Main Road" : address.trim();
        u.city = (city == null || city.isBlank()) ? "Hyderabad" : city.trim();
        u.diet = cleanDiet(diet);
        u.budget = budget > 0 ? budget : 500;
        u.allergensJson = serializeAllergens(allergens);
        return userRepo.save(u);
    }

    public UserEntity updateProfile(UserEntity u, String address, String city, String diet,
                                    List<String> allergens, Integer budget) {
        if (address != null) u.address = address.trim();
        if (city != null) u.city = city.trim();
        if (diet != null) u.diet = cleanDiet(diet);
        if (allergens != null) u.allergensJson = serializeAllergens(allergens);
        if (budget != null && budget > 0) u.budget = budget;
        return userRepo.save(u);
    }

    public Optional<UserEntity> login(String email, String password) {
        return userRepo.findByEmail(email.trim().toLowerCase())
                .filter(u -> verifyPassword(password, u.passwordHash));
    }

    public Optional<UserEntity> fromAuthHeader(String header) {
        if (header == null || !header.toLowerCase().startsWith("bearer ")) return Optional.empty();
        String token = header.substring(7).trim();
        return token.isEmpty() ? Optional.empty() : userRepo.findByToken(token);
    }

    public List<String> parseAllergens(String json) {
        try {
            return mapper.readValue(json == null ? "[]" : json, new TypeReference<>() {});
        } catch (Exception e) {
            return List.of();
        }
    }

    public Map<String, Object> toPublicUser(UserEntity u) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", u.id);
        m.put("email", u.email);
        m.put("name", u.name);
        m.put("address", u.address);
        m.put("city", u.city);
        m.put("diet", u.diet);
        m.put("allergens", parseAllergens(u.allergensJson));
        m.put("budget", u.budget);
        return m;
    }

    public String cleanDiet(String diet) {
        if (diet == null) return "veg";
        String d = diet.trim().toLowerCase();
        if (Set.of("jain", "veg", "eggetarian", "nonveg").contains(d)) return d;
        if (d.equals("non-veg") || d.equals("non_veg")) return "nonveg";
        return "veg";
    }

    private String serializeAllergens(List<String> allergens) {
        List<String> clean = allergens == null ? List.of() :
                allergens.stream().map(a -> a.trim().toLowerCase()).filter(a -> !a.isEmpty()).distinct().sorted().toList();
        try {
            return mapper.writeValueAsString(clean);
        } catch (Exception e) {
            return "[]";
        }
    }

    private String hashPassword(String password, String saltHex) {
        try {
            String salt = saltHex != null ? saltHex : randomHex(16);
            PBEKeySpec spec = new PBEKeySpec(password.toCharArray(), salt.getBytes(), 65536, 256);
            byte[] hash = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded();
            return salt + "$" + HexFormat.of().formatHex(hash);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    private boolean verifyPassword(String password, String stored) {
        int idx = stored.indexOf('$');
        if (idx < 0) return false;
        String expected = hashPassword(password, stored.substring(0, idx));
        return MessageDigest.isEqual(expected.getBytes(), stored.getBytes());
    }

    private String randomHex(int bytes) {
        byte[] b = new byte[bytes];
        rng.nextBytes(b);
        return HexFormat.of().formatHex(b);
    }
}
