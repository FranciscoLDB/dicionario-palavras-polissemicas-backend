package br.edu.utfpr.dicionario.service;

import jakarta.mail.BodyPart;
import jakarta.mail.Multipart;
import jakarta.mail.Session;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.mail.MailSendException;
import org.springframework.mail.javamail.JavaMailSender;

import java.util.ArrayList;
import java.util.List;
import java.util.Properties;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class SmtpEmailSenderTest {

    private static final String LINK = "https://exemplo.cloudfront.net/verificar-email?token=abc123";
    private static final String FROM = "dicionario@exemplo.com";

    private static JavaMailSender mailSender() {
        JavaMailSender sender = mock(JavaMailSender.class);
        when(sender.createMimeMessage()).thenAnswer(i -> new MimeMessage(Session.getInstance(new Properties())));
        return sender;
    }

    private static MimeMessage enviado(JavaMailSender sender) {
        ArgumentCaptor<MimeMessage> captor = ArgumentCaptor.forClass(MimeMessage.class);
        verify(sender).send(captor.capture());
        return captor.getValue();
    }

    /** Texto puro e HTML de uma mensagem multipart/alternative, em qualquer nível de aninhamento. */
    private static List<String> partes(Object conteudo) throws Exception {
        List<String> textos = new ArrayList<>();
        if (conteudo instanceof Multipart multipart) {
            for (int i = 0; i < multipart.getCount(); i++) {
                BodyPart parte = multipart.getBodyPart(i);
                textos.addAll(partes(parte.getContent()));
            }
        } else {
            textos.add(String.valueOf(conteudo));
        }
        return textos;
    }

    @Test
    void enviaComRemetenteNomeDestinatarioTextoEHtml() throws Exception {
        JavaMailSender sender = mailSender();

        new SmtpEmailSender(sender, FROM).sendVerification("maria@exemplo.com", "Maria", LINK);

        MimeMessage mensagem = enviado(sender);
        mensagem.saveChanges();
        InternetAddress de = (InternetAddress) mensagem.getFrom()[0];
        assertEquals(FROM, de.getAddress());
        assertEquals(SmtpEmailSender.SENDER_NAME, de.getPersonal());
        assertEquals("maria@exemplo.com", ((InternetAddress) mensagem.getAllRecipients()[0]).getAddress());
        assertTrue(mensagem.getSubject().contains("Confirme seu e-mail"));

        List<String> textos = partes(mensagem.getContent());
        assertEquals(2, textos.size(), "texto puro e HTML");
        assertTrue(textos.get(0).contains(LINK));
        assertTrue(textos.get(1).contains("href=\"" + LINK + "\""));
    }

    @Test
    void acentosDoAssuntoChegamIntactos() throws Exception {
        JavaMailSender sender = mailSender();

        new SmtpEmailSender(sender, FROM).sendContributionReceived("x@exemplo.com", "João", "Língua", "Idioma");

        MimeMessage mensagem = enviado(sender);
        assertTrue(mensagem.getSubject().startsWith("Recebemos sua sugestão"));
        assertTrue(partes(mensagem.getContent()).get(0).contains("Palavra: Língua"));
    }

    @Test
    void dadosDoUsuarioSaoEscapadosNoHtml() throws Exception {
        JavaMailSender sender = mailSender();

        new SmtpEmailSender(sender, FROM).sendVerification("x@exemplo.com", "<script>alert(1)</script>", LINK);

        String html = partes(enviado(sender).getContent()).get(1);
        assertFalse(html.contains("<script>"));
        assertTrue(html.contains("&lt;script&gt;"));
    }

    @Test
    void falhaDoServidorViraExcecao() {
        JavaMailSender sender = mailSender();
        doThrow(new MailSendException("535 autenticação recusada")).when(sender).send(any(MimeMessage.class));

        IllegalStateException erro = assertThrows(IllegalStateException.class,
                () -> new SmtpEmailSender(sender, FROM).sendVerification("x@exemplo.com", "X", LINK));
        assertTrue(erro.getMessage().contains("535"));
    }

    @Test
    void semRemetenteOuSemSenhaNaoInicia() {
        assertThrows(IllegalStateException.class, () -> new SmtpEmailSender(mailSender(), ""));
        assertThrows(IllegalStateException.class,
                () -> new SmtpEmailSender(FROM, "smtp.exemplo.com", 587, "", "", "", "us-east-2"));
    }
}
