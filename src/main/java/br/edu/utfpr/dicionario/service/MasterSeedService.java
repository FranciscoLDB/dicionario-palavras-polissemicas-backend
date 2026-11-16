package br.edu.utfpr.dicionario.service;

import br.edu.utfpr.dicionario.model.Role;
import br.edu.utfpr.dicionario.model.User;
import br.edu.utfpr.dicionario.model.UserStatus;
import br.edu.utfpr.dicionario.repository.UserRepository;
import br.edu.utfpr.dicionario.util.EmailNormalizer;
import br.edu.utfpr.dicionario.util.PasswordPolicy;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.util.UUID;

/** Cria o único MASTER do sistema. Só é chamado pelo seed, nunca pela API. */
@Service
public class MasterSeedService {

    public enum Outcome { CREATED, ALREADY_EXISTS, EMAIL_IN_USE }

    private final UserRepository users;
    private final PasswordEncoder passwordEncoder;
    private final Clock clock;

    public MasterSeedService(UserRepository users, PasswordEncoder passwordEncoder, Clock clock) {
        this.users = users;
        this.passwordEncoder = passwordEncoder;
        this.clock = clock;
    }

    public Outcome createIfMissing(String name, String email, String password) {
        if (!PasswordPolicy.isValid(password)) {
            throw new IllegalArgumentException("Senha do MASTER fora da política. " + PasswordPolicy.DESCRIPTION);
        }
        if (users.existsWithRole(Role.MASTER)) {
            return Outcome.ALREADY_EXISTS;
        }

        User master = new User();
        master.setUserId(UUID.randomUUID().toString());
        master.setEmail(EmailNormalizer.normalize(email));
        master.setName(name.strip());
        master.setPasswordHash(passwordEncoder.encode(password));
        master.setRole(Role.MASTER);
        master.setEmailVerified(true);
        master.setStatus(UserStatus.ACTIVE);
        master.setFailedLogins(0);
        master.setCreatedAt(clock.instant().toString());
        master.setCreatedBy("seed");
        return users.create(master) ? Outcome.CREATED : Outcome.EMAIL_IN_USE;
    }
}
