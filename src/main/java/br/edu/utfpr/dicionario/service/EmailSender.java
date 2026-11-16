package br.edu.utfpr.dicionario.service;

/** Envio de e-mails. Localmente só registra em log; na AWS será o Amazon SES. */
public interface EmailSender {

    /**
     * @param toEmail destinatário
     * @param name nome do destinatário, para a saudação
     * @param link endereço que a pessoa abre para confirmar o e-mail (válido por 24 horas)
     */
    void sendVerification(String toEmail, String name, String link);

    /**
     * Confirma ao colaborador que a sugestão foi recebida e está em análise.
     *
     * @param term palavra sugerida, como é exibida
     * @param senseTitle título do sentido sugerido
     */
    void sendContributionReceived(String toEmail, String name, String term, String senseTitle);

    /**
     * Avisa o colaborador de que a sugestão mudou de status.
     *
     * @param name nome do colaborador; nulo se a conta não existe mais
     * @param status novo status: IN_RECORDING, APPROVED ou REJECTED
     * @param reviewNote observação da equipe (o motivo, na rejeição); pode ser nula
     */
    void sendContributionStatus(String toEmail, String name, String term, String senseTitle,
                                String status, String reviewNote);
}
