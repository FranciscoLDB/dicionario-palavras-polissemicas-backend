package br.edu.utfpr.dicionario.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * "Envio" para desenvolvimento local: escreve o link no log em vez de mandar e-mail.
 * Só pode ser usado fora da AWS, porque o link contém o token de verificação.
 */
@Component
@ConditionalOnProperty(name = "app.email.provider", havingValue = "log", matchIfMissing = true)
public class LogEmailSender implements EmailSender {

    private static final Logger log = LoggerFactory.getLogger(LogEmailSender.class);

    @Override
    public void sendVerification(String toEmail, String name, String link) {
        log.info("[E-MAIL LOCAL] Verificação para {}: {}", toEmail, link);
    }

    @Override
    public void sendContributionReceived(String toEmail, String name, String term, String senseTitle) {
        log.info("[E-MAIL LOCAL] Sugestão recebida, para {}: \"{}\" ({})", toEmail, term, senseTitle);
    }

    @Override
    public void sendContributionStatus(String toEmail, String name, String term, String senseTitle,
                                       String status, String reviewNote) {
        log.info("[E-MAIL LOCAL] Sugestão {} , para {}: \"{}\" ({}){}", status, toEmail, term, senseTitle,
                reviewNote == null ? "" : " - observação: " + reviewNote);
    }
}
