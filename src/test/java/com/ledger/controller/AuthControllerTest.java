package com.ledger.controller;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.FilterType;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.method.annotation.AuthenticationPrincipalArgumentResolver;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import com.ledger.dto.AuthResponse;
import com.ledger.dto.LoginRequest;
import com.ledger.dto.RegisterRequest;
import com.ledger.dto.UserDto;
import com.ledger.exception.BadRequestException;
import com.ledger.exception.ConflictException;
import com.ledger.exception.GlobalExceptionHandler;
import com.ledger.exception.RateLimitExceededException;
import com.ledger.exception.ResourceNotFoundException;
import com.ledger.model.User;
import com.ledger.security.JwtAuthenticationFilter;
import com.ledger.service.AuthService;

@WebMvcTest(
    controllers = AuthController.class,
    excludeFilters = @ComponentScan.Filter(type = FilterType.ASSIGNABLE_TYPE, classes = JwtAuthenticationFilter.class)
)
@AutoConfigureMockMvc(addFilters = false)
@Import({GlobalExceptionHandler.class, AuthControllerTest.PrincipalResolver.class})
class AuthControllerTest {

  @Autowired
  private MockMvc mockMvc;

  @MockitoBean
  private AuthService authService;

  @AfterEach
  void clearSecurityContext() {
    SecurityContextHolder.clearContext();
  }

  @Test
  void registerReturnsTokens() throws Exception {
    when(authService.register(new RegisterRequest("Ada", "Lovelace", "ada@ledger.test", "password1")))
        .thenReturn(tokens());

    mockMvc.perform(post("/api/auth/register")
            .contentType(MediaType.APPLICATION_JSON)
            .content("""
                {"firstName":"Ada","lastName":"Lovelace","email":"ada@ledger.test","password":"password1"}
                """))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.accessToken").value("access-token"))
        .andExpect(jsonPath("$.tokenType").value("Bearer"))
        .andExpect(jsonPath("$.expiresInSeconds").value(900))
        .andExpect(jsonPath("$.refreshToken").value("refresh-token"))
        .andExpect(jsonPath("$.user.email").value("ada@ledger.test"))
        .andExpect(jsonPath("$.user.role").value("USER"));

    verify(authService).register(new RegisterRequest("Ada", "Lovelace", "ada@ledger.test", "password1"));
  }

  @Test
  void registerRejectsInvalidBody() throws Exception {
    mockMvc.perform(post("/api/auth/register")
            .contentType(MediaType.APPLICATION_JSON)
            .content("""
                {"email":"not-an-email","password":"short"}
                """))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.message").value("Validation failed"))
        .andExpect(jsonPath("$.fieldErrors.email").isNotEmpty())
        .andExpect(jsonPath("$.fieldErrors.password").isNotEmpty());

    verify(authService, never()).register(any());
  }

  @Test
  void registerReturnsConflictWhenEmailIsTaken() throws Exception {
    when(authService.register(any(RegisterRequest.class)))
        .thenThrow(new ConflictException("Email is already registered"));

    mockMvc.perform(post("/api/auth/register")
            .contentType(MediaType.APPLICATION_JSON)
            .content("""
                {"email":"ada@ledger.test","password":"password1"}
                """))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.message").value("Email is already registered"));
  }

  @Test
  void loginReturnsTokens() throws Exception {
    when(authService.login(new LoginRequest("ada@ledger.test", "password1"))).thenReturn(tokens());

    mockMvc.perform(post("/api/auth/login")
            .contentType(MediaType.APPLICATION_JSON)
            .content("""
                {"email":"ada@ledger.test","password":"password1"}
                """))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.accessToken").value("access-token"))
        .andExpect(jsonPath("$.user.id").value(7));

    verify(authService).login(new LoginRequest("ada@ledger.test", "password1"));
  }

  @Test
  void loginRejectsBadCredentials() throws Exception {
    when(authService.login(any(LoginRequest.class)))
        .thenThrow(new BadCredentialsException("Invalid email or password"));

    mockMvc.perform(post("/api/auth/login")
            .contentType(MediaType.APPLICATION_JSON)
            .content("""
                {"email":"ada@ledger.test","password":"wrong-password"}
                """))
        .andExpect(status().isUnauthorized())
        .andExpect(jsonPath("$.message").value("Invalid email or password"));
  }

  @Test
  void loginRejectsLockedAccount() throws Exception {
    when(authService.login(any(LoginRequest.class)))
        .thenThrow(new BadRequestException("Account is locked"));

    mockMvc.perform(post("/api/auth/login")
            .contentType(MediaType.APPLICATION_JSON)
            .content("""
                {"email":"ada@ledger.test","password":"password1"}
                """))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.message").value("Account is locked"));
  }

  @Test
  void loginRejectsTooManyAttempts() throws Exception {
    when(authService.login(any(LoginRequest.class)))
        .thenThrow(new RateLimitExceededException("Too many requests"));

    mockMvc.perform(post("/api/auth/login")
            .contentType(MediaType.APPLICATION_JSON)
            .content("""
                {"email":"ada@ledger.test","password":"password1"}
                """))
        .andExpect(status().isTooManyRequests())
        .andExpect(jsonPath("$.message").value("Too many requests"));
  }

  @Test
  void loginRejectsMissingPassword() throws Exception {
    mockMvc.perform(post("/api/auth/login")
            .contentType(MediaType.APPLICATION_JSON)
            .content("""
                {"email":"ada@ledger.test"}
                """))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.fieldErrors.password").isNotEmpty());

    verify(authService, never()).login(any());
  }

  @Test
  void refreshReturnsRotatedTokens() throws Exception {
    when(authService.refresh("refresh-token")).thenReturn(tokens());

    mockMvc.perform(post("/api/auth/refresh")
            .contentType(MediaType.APPLICATION_JSON)
            .content("""
                {"refreshToken":"refresh-token"}
                """))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.refreshToken").value("refresh-token"));

    verify(authService).refresh("refresh-token");
  }

  @Test
  void refreshRejectsBlankToken() throws Exception {
    mockMvc.perform(post("/api/auth/refresh")
            .contentType(MediaType.APPLICATION_JSON)
            .content("""
                {"refreshToken":" "}
                """))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.fieldErrors.refreshToken").isNotEmpty());

    verify(authService, never()).refresh(any());
  }

  @Test
  void refreshRejectsInvalidToken() throws Exception {
    when(authService.refresh("expired")).thenThrow(new BadRequestException("Invalid refresh token"));

    mockMvc.perform(post("/api/auth/refresh")
            .contentType(MediaType.APPLICATION_JSON)
            .content("""
                {"refreshToken":"expired"}
                """))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.message").value("Invalid refresh token"));
  }

  @Test
  void logoutReturnsNoContent() throws Exception {
    mockMvc.perform(post("/api/auth/logout")
            .contentType(MediaType.APPLICATION_JSON)
            .content("""
                {"refreshToken":"refresh-token"}
                """))
        .andExpect(status().isNoContent());

    verify(authService).logout("refresh-token");
  }

  @Test
  void logoutRejectsBlankToken() throws Exception {
    mockMvc.perform(post("/api/auth/logout")
            .contentType(MediaType.APPLICATION_JSON)
            .content("""
                {"refreshToken":""}
                """))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.fieldErrors.refreshToken").isNotEmpty());

    verify(authService, never()).logout(any());
  }

  @Test
  void meReturnsCurrentUser() throws Exception {
    User principal = new User();
    principal.setId(7L);
    authenticate(principal);
    when(authService.me(7L)).thenReturn(profile());

    mockMvc.perform(get("/api/auth/me"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.id").value(7))
        .andExpect(jsonPath("$.email").value("ada@ledger.test"))
        .andExpect(jsonPath("$.status").value("ACTIVE"));

    verify(authService).me(7L);
  }

  @Test
  void meRejectsMissingPrincipal() throws Exception {
    mockMvc.perform(get("/api/auth/me"))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.message").value("User not found"));

    verify(authService, never()).me(any());
  }

  @Test
  void meReturnsNotFoundWhenUserDisappears() throws Exception {
    User principal = new User();
    principal.setId(7L);
    authenticate(principal);
    when(authService.me(7L)).thenThrow(new ResourceNotFoundException("User not found"));

    mockMvc.perform(get("/api/auth/me"))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.message").value("User not found"));
  }

  private void authenticate(User user) {
    SecurityContextHolder.getContext().setAuthentication(
        new UsernamePasswordAuthenticationToken(user, null, List.of())
    );
  }

  private AuthResponse tokens() {
    return AuthResponse.of("access-token", 900, "refresh-token", profile());
  }

  private UserDto profile() {
    return new UserDto(7L, "ada@ledger.test", "Ada", "Lovelace", "USER", "ACTIVE", Instant.parse("2026-01-01T00:00:00Z"));
  }

  static class PrincipalResolver implements WebMvcConfigurer {
    @Override
    public void addArgumentResolvers(List<HandlerMethodArgumentResolver> resolvers) {
      resolvers.add(new AuthenticationPrincipalArgumentResolver());
    }
  }
}
