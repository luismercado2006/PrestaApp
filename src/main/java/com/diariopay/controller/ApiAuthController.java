package com.diariopay.controller;

import com.diariopay.model.User;
import com.diariopay.repository.UserRepository;
import com.diariopay.service.JwtService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.web.bind.annotation.*;

import java.util.LinkedHashMap;
import java.util.Map;

/** Login para la app móvil: devuelve un token JWT. */
@RestController
@RequestMapping("/api/auth")
public class ApiAuthController {

    @Autowired private UserRepository userRepo;
    @Autowired private BCryptPasswordEncoder encoder;
    @Autowired private JwtService jwtService;

    @PostMapping("/login")
    public ResponseEntity<?> login(@RequestBody Map<String, String> body) {
        String username = body.getOrDefault("username", "").trim().toLowerCase();
        String password = body.getOrDefault("password", "");

        User user = userRepo.findByUsername(username).orElse(null);
        // Mismo mensaje en ambos casos para no revelar si el usuario existe
        if (user == null || !encoder.matches(password, user.getPassword())) {
            return ResponseEntity.status(401).body(Map.of("ok", false, "error", "Usuario o contraseña incorrectos"));
        }

        Map<String, Object> resp = new LinkedHashMap<>();
        resp.put("ok", true);
        resp.put("token", jwtService.generate(user.getId(), user.getUsername(), user.getRole()));
        resp.put("name", user.getName());
        resp.put("username", user.getUsername());
        resp.put("role", user.getRole());
        return ResponseEntity.ok(resp);
    }

    /** Registro para la app móvil (misma lógica que POST /register de la web, sin CSRF). */
    @PostMapping("/register")
    public ResponseEntity<?> register(@RequestBody Map<String, String> body) {
        String username = body.getOrDefault("username", "").trim().toLowerCase();
        String password = body.getOrDefault("password", "");
        String name     = body.getOrDefault("name", "").trim();

        if (name.isBlank() || username.isBlank()) {
            return ResponseEntity.badRequest().body(Map.of("ok", false, "error", "Nombre y usuario son obligatorios"));
        }
        if (password.length() < 4) {
            return ResponseEntity.badRequest().body(Map.of("ok", false, "error", "La contraseña debe tener al menos 4 caracteres"));
        }
        if (userRepo.existsByUsername(username)) {
            return ResponseEntity.badRequest().body(Map.of("ok", false, "error", "El usuario ya existe"));
        }
        User user = new User();
        user.setUsername(username);
        user.setPassword(encoder.encode(password));
        user.setName(name);
        user.setPremiumExpiresAt(java.time.LocalDateTime.now().plusMonths(1));
        user.setPruebaExpiraEn(java.time.LocalDateTime.now().plusDays(2));
        userRepo.save(user);
        return ResponseEntity.ok(Map.of("ok", true));
    }
}
