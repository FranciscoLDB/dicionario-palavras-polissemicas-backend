package br.edu.utfpr.dicionario;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication
public class Application {

    /** Usado só na execução local; no Lambda a entrada é o {@link StreamLambdaHandler}. */
    public static void main(String[] args) {
        SpringApplication.run(Application.class, args);
    }
}
