package br.edu.utfpr.dicionario;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.autoconfigure.security.servlet.UserDetailsServiceAutoConfiguration;

// A autenticação é por JWT próprio; o usuário em memória que o Spring Security cria por padrão não é usado.
@SpringBootApplication(exclude = UserDetailsServiceAutoConfiguration.class)
public class Application {

    /** Usado só na execução local; no Lambda a entrada é o {@link StreamLambdaHandler}. */
    public static void main(String[] args) {
        SpringApplication.run(Application.class, args);
    }
}
