package br.edu.utfpr.dicionario.service;

import br.edu.utfpr.dicionario.dto.LoginResponse;
import br.edu.utfpr.dicionario.dto.UserResponse;
import br.edu.utfpr.dicionario.model.User;
import br.edu.utfpr.dicionario.model.UserStatus;
import br.edu.utfpr.dicionario.repository.UserRepository;
import br.edu.utfpr.dicionario.util.EmailNormalizer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.util.Optional;

@Service
public class AuthService {

    private static final Logger log = LoggerFactory.getLogger(AuthService.class);

    private final UserRepository users;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;
    /** Hash de uma senha qualquer, para gastar o mesmo tempo quando o e-mail não existe. */
    private final String dummyHash;

    public AuthService(UserRepository users, PasswordEncoder passwordEncoder, JwtService jwtService) {
        this.users = users;
        this.passwordEncoder = passwordEncoder;
        this.jwtService = jwtService;
        this.dummyHash = passwordEncoder.encode("senha-que-ninguem-usa");
    }

    public LoginResponse login(String email, String password) {
        Optional<User> found = users.findByEmail(EmailNormalizer.normalize(email));

        // A mesma resposta e o mesmo custo para "e-mail não existe" e "senha errada":
        // quem tenta adivinhar não descobre quais e-mails têm conta.
        boolean passwordOk = passwordEncoder.matches(password, found.map(User::getPasswordHash).orElse(dummyHash));
        if (found.isEmpty() || !passwordOk) {
            log.info("Login recusado: credenciais inválidas{}", found.map(u -> " (userId=" + u.getUserId() + ")").orElse(""));
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "E-mail ou senha inválidos.");
        }

        User user = found.get();
        if (user.getStatus() == UserStatus.BLOCKED) {
            log.info("Login recusado: conta bloqueada (userId={})", user.getUserId());
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Conta bloqueada. Fale com a administração.");
        }

        log.info("Login realizado (userId={}, role={})", user.getUserId(), user.getRole());
        return new LoginResponse(jwtService.issue(user), "Bearer",
                JwtService.ACCESS_TOKEN_TTL.toSeconds(), UserResponse.from(user));
    }

    /** Dados atuais do usuário, lidos do banco (o token pode estar defasado em até 15 minutos). */
    public UserResponse me(String userId) {
        return users.findById(userId)
                .filter(u -> u.getStatus() != UserStatus.BLOCKED)
                .map(UserResponse::from)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Sessão inválida."));
    }
}
