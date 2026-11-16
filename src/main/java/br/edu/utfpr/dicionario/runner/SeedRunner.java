package br.edu.utfpr.dicionario.runner;

import br.edu.utfpr.dicionario.repository.TablesInitializer;
import br.edu.utfpr.dicionario.service.MasterSeedService;
import br.edu.utfpr.dicionario.service.SeedService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.CommandLineRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * Executa o seed pela linha de comando (perfil "seed") e encerra. Não roda no Lambda.
 * Uso: ver o README do repositório.
 */
@Component
@Profile("seed")
public class SeedRunner implements CommandLineRunner {

    private static final Logger log = LoggerFactory.getLogger(SeedRunner.class);

    private final SeedService seedService;
    private final MasterSeedService masterSeedService;
    private final TablesInitializer tablesInitializer;
    private final Path file;
    private final boolean createTables;
    private final String masterName;
    private final String masterEmail;
    private final String masterPassword;

    public SeedRunner(SeedService seedService, MasterSeedService masterSeedService,
                      TablesInitializer tablesInitializer,
                      @Value("${seed.file:seed/words.json}") Path file,
                      @Value("${seed.create-tables:false}") boolean createTables,
                      @Value("${MASTER_NAME:Master}") String masterName,
                      @Value("${MASTER_EMAIL:}") String masterEmail,
                      @Value("${MASTER_PASSWORD:}") String masterPassword) {
        this.seedService = seedService;
        this.masterSeedService = masterSeedService;
        this.tablesInitializer = tablesInitializer;
        this.file = file;
        this.createTables = createTables;
        this.masterName = masterName;
        this.masterEmail = masterEmail;
        this.masterPassword = masterPassword;
    }

    @Override
    public void run(String... args) throws Exception {
        if (createTables) {
            List<String> created = tablesInitializer.createIfMissing();
            if (!created.isEmpty()) {
                log.info("Tabelas criadas: {}", created);
            }
        }

        try (InputStream json = Files.newInputStream(file)) {
            SeedService.Result result = seedService.load(json);
            log.info("Palavras: {} criada(s), {} já existia(m)", result.created(), result.skipped());
        }

        // A senha vem só de variável de ambiente e nunca é registrada em log.
        if (masterEmail.isBlank() || masterPassword.isBlank()) {
            log.info("MASTER: não criado (defina MASTER_EMAIL e MASTER_PASSWORD para criar)");
        } else {
            log.info("MASTER: {}", masterSeedService.createIfMissing(masterName, masterEmail, masterPassword));
        }
    }
}
