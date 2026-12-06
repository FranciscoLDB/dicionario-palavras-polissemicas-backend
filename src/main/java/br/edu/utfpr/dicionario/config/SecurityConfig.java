package br.edu.utfpr.dicionario.config;

import br.edu.utfpr.dicionario.security.JwtAuthenticationFilter;
import br.edu.utfpr.dicionario.security.SecurityProblemHandler;
import br.edu.utfpr.dicionario.service.JwtService;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.access.hierarchicalroles.RoleHierarchy;
import org.springframework.security.access.hierarchicalroles.RoleHierarchyImpl;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;

import static br.edu.utfpr.dicionario.config.WebConfig.API_PREFIX;

@Configuration
@EnableMethodSecurity
public class SecurityConfig {

    static final int BCRYPT_COST = 10;

    /**
     * Regra geral: tudo exige login, exceto o que está listado aqui.
     * Rota nova nasce protegida; para ser pública precisa ser adicionada de propósito.
     * Só existe quando há servidor web: o seed pela linha de comando roda sem ele.
     */
    @Bean
    @ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
    public SecurityFilterChain securityFilterChain(HttpSecurity http, JwtService jwtService,
                                                   SecurityProblemHandler problemHandler) throws Exception {
        return http
                // Sem sessão no servidor e sem formulário: a identidade vem só do JWT.
                // O CSRF do Spring fica desligado porque o único cookie (refresh) é SameSite=Strict.
                .csrf(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers("/error").permitAll()
                        .requestMatchers(HttpMethod.GET,
                                API_PREFIX + "/health",
                                API_PREFIX + "/words",
                                API_PREFIX + "/words/**").permitAll()
                        // refresh e logout se identificam pelo cookie, não pelo access token
                        .requestMatchers(HttpMethod.POST,
                                API_PREFIX + "/auth/login",
                                API_PREFIX + "/auth/register",
                                API_PREFIX + "/auth/verify-email",
                                API_PREFIX + "/auth/refresh",
                                API_PREFIX + "/auth/logout").permitAll()
                        // Gestão de usuários: só o MASTER (o AdminService confere de novo no banco).
                        .requestMatchers(API_PREFIX + "/admin/users/**",
                                API_PREFIX + "/admin/admins/**").hasRole("MASTER")
                        // Excluir palavra ou sentido: só o MASTER.
                        .requestMatchers(HttpMethod.DELETE, API_PREFIX + "/admin/words/**").hasRole("MASTER")
                        // Portal de administração: ADMIN ou MASTER (o MASTER herda pela hierarquia).
                        // O que cada um pode fazer lá dentro é decidido no AdminService.
                        .requestMatchers(API_PREFIX + "/admin/**").hasRole("ADMIN")
                        .anyRequest().authenticated())
                .exceptionHandling(e -> e
                        .authenticationEntryPoint(problemHandler)
                        .accessDeniedHandler(problemHandler))
                .addFilterBefore(new JwtAuthenticationFilter(jwtService), UsernamePasswordAuthenticationFilter.class)
                .build();
    }

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder(BCRYPT_COST);
    }

    /** MASTER pode tudo que ADMIN pode, e ADMIN tudo que USER pode. */
    @Bean
    public RoleHierarchy roleHierarchy() {
        return RoleHierarchyImpl.withDefaultRolePrefix()
                .role("MASTER").implies("ADMIN")
                .role("ADMIN").implies("USER")
                .build();
    }
}
