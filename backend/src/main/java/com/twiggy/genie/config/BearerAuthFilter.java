package com.twiggy.genie.config;

import com.twiggy.genie.model.UserEntity;
import com.twiggy.genie.repo.UserRepository;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.Optional;

@Component
public class BearerAuthFilter extends OncePerRequestFilter {
    private final UserRepository userRepo;

    public BearerAuthFilter(UserRepository userRepo) {
        this.userRepo = userRepo;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain)
            throws ServletException, IOException {
        String path = req.getRequestURI();
        if (path.startsWith("/mcp") && !"OPTIONS".equalsIgnoreCase(req.getMethod())) {
            String auth = req.getHeader("Authorization");
            String token = (auth != null && auth.toLowerCase().startsWith("bearer "))
                    ? auth.substring(7).trim() : "";
            Optional<UserEntity> userOpt = token.isEmpty() ? Optional.empty() : userRepo.findByToken(token);
            if (userOpt.isEmpty()) {
                res.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
                res.setContentType("application/json");
                res.getWriter().write("{\"error\":\"Unauthorized: provide Authorization: Bearer <token>\"}");
                return;
            }
            UserContext.set(userOpt.get());
            try {
                chain.doFilter(req, res);
            } finally {
                UserContext.clear();
            }
            return;
        }
        chain.doFilter(req, res);
    }
}
