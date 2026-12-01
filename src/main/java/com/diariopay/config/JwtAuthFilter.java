package com.diariopay.config;

import com.diariopay.model.User;
import com.diariopay.repository.UserRepository;
import com.diariopay.service.JwtService;
import io.jsonwebtoken.Claims;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.List;
import java.util.Optional;

/**
 * Autentica peticiones con "Authorization: Bearer <token>".
 *
 * Tus controllers leen el usuario de session.getAttribute("userId"). Para no
 * tocar ninguno, este filtro crea una sesión TEMPORAL solo durante la petición,
 * le pone userId y la destruye al terminar. La web sigue usando su cookie normal.
 */
@Component
public class JwtAuthFilter extends OncePerRequestFilter {

    @Autowired private JwtService jwtService;
    @Autowired private UserRepository userRepo;

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {

        String header = request.getHeader("Authorization");
        if (header == null || !header.startsWith("Bearer ")) {
            chain.doFilter(request, response);
            return;
        }

        Claims claims = jwtService.parse(header.substring(7));
        if (claims == null) {
            response.setStatus(401);
            response.setContentType("application/json");
            response.getWriter().write("{\"error\":\"Token inválido o vencido\"}");
            return;
        }

        Optional<User> opt = userRepo.findById(claims.getSubject());
        if (opt.isEmpty()) {
            response.setStatus(401);
            response.setContentType("application/json");
            response.getWriter().write("{\"error\":\"Usuario no existe\"}");
            return;
        }
        User user = opt.get();

        var auth = new UsernamePasswordAuthenticationToken(
                user.getUsername(), null,
                List.of(new SimpleGrantedAuthority("ROLE_" + user.getRole())));
        SecurityContextHolder.getContext().setAuthentication(auth);

        boolean sesionNueva = request.getSession(false) == null;
        HttpSession session = request.getSession(true);
        session.setAttribute("userId", user.getId());
        try {
            chain.doFilter(request, response);
        } finally {
            if (sesionNueva) {
                try { session.invalidate(); } catch (IllegalStateException ignored) {}
            }
            SecurityContextHolder.clearContext();
        }
    }
}
