package br.edu.utfpr.dicionario.service;

import jakarta.mail.MessagingException;
import jakarta.mail.internet.MimeMessage;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.mail.MailException;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Component;

import java.io.UnsupportedEncodingException;
import java.nio.charset.StandardCharsets;
import java.util.Properties;

/**
 * Envio por SMTP. Ativo quando EMAIL_PROVIDER=smtp. Em dev, usa o Gmail do projeto com uma
 * senha de app (smtp.gmail.com, porta 587, STARTTLS): quem envia é o próprio Google, então os
 * e-mails passam nas checagens de SPF/DKIM/DMARC sem domínio próprio.
 * <p>
 * A senha vem de:
 * - desenvolvimento local: variável SMTP_PASSWORD;
 * - AWS: parâmetro SecureString do SSM indicado por SMTP_PASSWORD_PARAMETER, lido uma vez
 *   na inicialização. A senha nunca fica no código nem em log.
 */
@Component
@ConditionalOnProperty(name = "app.email.provider", havingValue = "smtp")
public class SmtpEmailSender extends TemplatedEmailSender {

    static final String SENDER_NAME = "Dicionário de Palavras Polissêmicas";
    private static final String TIMEOUT_MS = "10000";

    private final JavaMailSender mailSender;
    private final String from;

    @Autowired
    public SmtpEmailSender(@Value("${app.email.from:}") String from,
                           @Value("${app.email.smtp.host:smtp.gmail.com}") String host,
                           @Value("${app.email.smtp.port:587}") int port,
                           @Value("${app.email.smtp.username:}") String username,
                           @Value("${app.email.smtp.password:}") String password,
                           @Value("${app.email.smtp.password-parameter:}") String passwordParameter,
                           @Value("${app.aws.region}") String region) {
        this(mailSender(host, port, username.isBlank() ? from : username,
                ParameterStore.secret(password, passwordParameter, region)), from);
    }

    SmtpEmailSender(JavaMailSender mailSender, String from) {
        if (from == null || from.isBlank()) {
            throw new IllegalStateException("Remetente não configurado: defina EMAIL_FROM.");
        }
        this.mailSender = mailSender;
        this.from = from;
    }

    private static JavaMailSender mailSender(String host, int port, String username, String password) {
        if (password == null || password.isBlank()) {
            throw new IllegalStateException(
                    "Senha do SMTP não configurada: defina SMTP_PASSWORD (local) ou SMTP_PASSWORD_PARAMETER (AWS).");
        }
        JavaMailSenderImpl sender = new JavaMailSenderImpl();
        sender.setHost(host);
        sender.setPort(port);
        sender.setUsername(username);
        sender.setPassword(password);
        sender.setDefaultEncoding(StandardCharsets.UTF_8.name());
        Properties props = sender.getJavaMailProperties();
        props.put("mail.transport.protocol", "smtp");
        props.put("mail.smtp.auth", "true");
        // Conexão sempre criptografada: sem STARTTLS, o envio falha em vez de seguir em texto puro.
        props.put("mail.smtp.starttls.enable", "true");
        props.put("mail.smtp.starttls.required", "true");
        props.put("mail.smtp.ssl.checkserveridentity", "true");
        props.put("mail.smtp.connectiontimeout", TIMEOUT_MS);
        props.put("mail.smtp.timeout", TIMEOUT_MS);
        props.put("mail.smtp.writetimeout", TIMEOUT_MS);
        return sender;
    }

    @Override
    protected void send(String toEmail, String subject, String text, String html) {
        try {
            MimeMessage message = mailSender.createMimeMessage();
            MimeMessageHelper helper = new MimeMessageHelper(message, true, StandardCharsets.UTF_8.name());
            helper.setFrom(from, SENDER_NAME);
            helper.setTo(toEmail);
            helper.setSubject(subject);
            helper.setText(text, html);
            mailSender.send(message);
        } catch (MessagingException | UnsupportedEncodingException | MailException e) {
            // A mensagem da exceção do Jakarta Mail não inclui a senha.
            throw new IllegalStateException("Falha no envio por SMTP: " + e.getMessage(), e);
        }
    }
}
