package ru.quard0r.kcrbackend.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

@Component
public class InternalTokenImpersonationFilter extends OncePerRequestFilter {

    public static final String INTERNAL_TOKEN_HEADER = "X-Internal-Token";
    public static final String USER_ID_HEADER = "X-Kcr-User-Id";

    private final CustomUserDetailsService userDetailsService;
    private final AuthenticationEntryPoint authenticationEntryPoint;
    private final String internalToken;

    public InternalTokenImpersonationFilter(CustomUserDetailsService userDetailsService,
                                            AuthenticationEntryPoint authenticationEntryPoint,
                                            @Value("${app.ml.internal-token}") String internalToken)
    {
        this.userDetailsService = userDetailsService;
        this.authenticationEntryPoint = authenticationEntryPoint;
        this.internalToken = internalToken;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException
    {
        String token = request.getHeader(INTERNAL_TOKEN_HEADER);
        String userId = request.getHeader(USER_ID_HEADER);
        if (!StringUtils.hasLength(token) || !StringUtils.hasLength(userId)) {
            filterChain.doFilter(request, response);
            return;
        }
        if (!tokenMatches(token)) {
            reject(request, response, "Invalid internal token");
            return;
        }
        long id;
        try {
            id = Long.parseLong(userId);
        } catch (NumberFormatException e) {
            reject(request, response, "Malformed impersonated user id");
            return;
        }
        CustomUserDetails principal;
        try {
            principal = userDetailsService.loadUserById(id);
        } catch (UsernameNotFoundException e) {
            reject(request, response, "Unknown impersonated user");
            return;
        }
        SecurityContextHolder.getContext().setAuthentication(new UserAuthenticationToken(principal));
        filterChain.doFilter(request, response);
    }

    private boolean tokenMatches(String providedToken) {
        return MessageDigest.isEqual(internalToken.getBytes(StandardCharsets.UTF_8),
                providedToken.getBytes(StandardCharsets.UTF_8));
    }

    private void reject(HttpServletRequest request, HttpServletResponse response, String reason)
            throws ServletException, IOException
    {
        authenticationEntryPoint.commence(request, response, new BadCredentialsException(reason));
    }
}
