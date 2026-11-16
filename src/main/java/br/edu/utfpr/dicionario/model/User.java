package br.edu.utfpr.dicionario.model;

import software.amazon.awssdk.enhanced.dynamodb.mapper.annotations.DynamoDbBean;
import software.amazon.awssdk.enhanced.dynamodb.mapper.annotations.DynamoDbPartitionKey;

import java.util.List;

/** Item da tabela users. Ver docs/DATA_MODEL.md. */
@DynamoDbBean
public class User {

    private String userId;
    private String email;
    private String name;
    private String passwordHash;
    private Role role;
    private Boolean emailVerified;
    private UserStatus status;
    private Integer failedLogins;
    private String lockedUntil;
    private String verificationWindowStart;
    private Integer verificationSentCount;
    private List<ContributionRef> contributions;
    private String createdAt;
    private String createdBy;

    /**
     * Referências às contribuições enviadas, na ordem de envio. Mapeado aqui para que uma
     * gravação do usuário inteiro não apague a lista; quem acrescenta é o ContributionRepository.
     */
    public List<ContributionRef> getContributions() { return contributions; }
    public void setContributions(List<ContributionRef> contributions) { this.contributions = contributions; }

    @DynamoDbPartitionKey
    public String getUserId() { return userId; }
    public void setUserId(String userId) { this.userId = userId; }

    /** Sempre normalizado (sem espaços, minúsculo). */
    public String getEmail() { return email; }
    public void setEmail(String email) { this.email = email; }

    public String getName() { return name; }
    public void setName(String name) { this.name = name; }

    /** Hash BCrypt; a senha nunca é guardada. */
    public String getPasswordHash() { return passwordHash; }
    public void setPasswordHash(String passwordHash) { this.passwordHash = passwordHash; }

    public Role getRole() { return role; }
    public void setRole(Role role) { this.role = role; }

    public Boolean getEmailVerified() { return emailVerified; }
    public void setEmailVerified(Boolean emailVerified) { this.emailVerified = emailVerified; }

    public UserStatus getStatus() { return status; }
    public void setStatus(UserStatus status) { this.status = status; }

    public Integer getFailedLogins() { return failedLogins; }
    public void setFailedLogins(Integer failedLogins) { this.failedLogins = failedLogins; }

    public String getLockedUntil() { return lockedUntil; }
    public void setLockedUntil(String lockedUntil) { this.lockedUntil = lockedUntil; }

    /** Início da janela de 1 hora usada para limitar os reenvios do e-mail de verificação. */
    public String getVerificationWindowStart() { return verificationWindowStart; }
    public void setVerificationWindowStart(String verificationWindowStart) {
        this.verificationWindowStart = verificationWindowStart;
    }

    public Integer getVerificationSentCount() { return verificationSentCount; }
    public void setVerificationSentCount(Integer verificationSentCount) {
        this.verificationSentCount = verificationSentCount;
    }

    public String getCreatedAt() { return createdAt; }
    public void setCreatedAt(String createdAt) { this.createdAt = createdAt; }

    public String getCreatedBy() { return createdBy; }
    public void setCreatedBy(String createdBy) { this.createdBy = createdBy; }

    public boolean isVerified() {
        return Boolean.TRUE.equals(emailVerified);
    }
}
