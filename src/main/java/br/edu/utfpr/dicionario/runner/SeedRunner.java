package br.edu.utfpr.dicionario.runner;

import br.edu.utfpr.dicionario.repository.WordsTableInitializer;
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

/**
 * Executa o seed pela linha de comando (perfil "seed") e encerra. Não roda no Lambda.
 * Uso: ver o README do repositório.
 */
@Component
@Profile("seed")
public class SeedRunner implements CommandLineRunner {

    private static final Logger log = LoggerFactory.getLogger(SeedRunner.class);

    private final SeedService seedService;
    private final WordsTableInitializer tableInitializer;
    private final Path file;
    private final boolean createTable;
    private final String tableName;

    public SeedRunner(SeedService seedService, WordsTableInitializer tableInitializer,
                      @Value("${seed.file:seed/words.json}") Path file,
                      @Value("${seed.create-table:false}") boolean createTable,
                      @Value("${app.dynamodb.words-table}") String tableName) {
        this.seedService = seedService;
        this.tableInitializer = tableInitializer;
        this.file = file;
        this.createTable = createTable;
        this.tableName = tableName;
    }

    @Override
    public void run(String... args) throws Exception {
        if (createTable && tableInitializer.createIfMissing()) {
            log.info("Tabela {} criada", tableName);
        }
        try (InputStream json = Files.newInputStream(file)) {
            SeedService.Result result = seedService.load(json);
            log.info("Seed em {}: {} palavra(s) criada(s), {} já existia(m)",
                    tableName, result.created(), result.skipped());
        }
    }
}
