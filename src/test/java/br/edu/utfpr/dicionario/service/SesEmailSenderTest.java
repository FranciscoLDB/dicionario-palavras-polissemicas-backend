package br.edu.utfpr.dicionario.service;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import software.amazon.awssdk.services.sesv2.SesV2Client;
import software.amazon.awssdk.services.sesv2.model.Message;
import software.amazon.awssdk.services.sesv2.model.SendEmailRequest;

import java.util.List;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

class SesEmailSenderTest {

    private static final String LINK = "https://exemplo.cloudfront.net/verificar-email?token=abc123";

    @SuppressWarnings("unchecked")
    private static SendEmailRequest capturar(SesV2Client ses) {
        ArgumentCaptor<Consumer<SendEmailRequest.Builder>> captor = ArgumentCaptor.forClass(Consumer.class);
        verify(ses).sendEmail(captor.capture());
        SendEmailRequest.Builder builder = SendEmailRequest.builder();
        captor.getValue().accept(builder);
        return builder.build();
    }

    @Test
    void montaOEmailComRemetenteDestinatarioELink() {
        SesV2Client ses = mock(SesV2Client.class);

        new SesEmailSender(ses, "nao-responda@exemplo.com").sendVerification("maria@exemplo.com", "Maria", LINK);

        SendEmailRequest request = capturar(ses);
        assertEquals("nao-responda@exemplo.com", request.fromEmailAddress());
        assertEquals(List.of("maria@exemplo.com"), request.destination().toAddresses());
        Message message = request.content().simple();
        assertTrue(message.subject().data().contains("Confirme seu e-mail"));
        assertTrue(message.body().text().data().contains(LINK));
        assertTrue(message.body().text().data().contains("Maria"));
        assertTrue(message.body().html().data().contains("href=\"" + LINK + "\""));
    }

    @Test
    void nomeComHtmlNaoViraMarcacaoNoEmail() {
        SesV2Client ses = mock(SesV2Client.class);

        new SesEmailSender(ses, "nao-responda@exemplo.com")
                .sendVerification("x@exemplo.com", "<script>alert(1)</script>", LINK);

        String html = capturar(ses).content().simple().body().html().data();
        assertFalse(html.contains("<script>"));
        assertTrue(html.contains("&lt;script&gt;"));
    }

    @Test
    void semRemetenteNaoInicia() {
        assertThrows(IllegalStateException.class, () -> new SesEmailSender(mock(SesV2Client.class), ""));
    }
}
