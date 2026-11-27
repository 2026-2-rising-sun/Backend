package com.shoppinglive.commercecore.product.entity;

import jakarta.persistence.*;
import java.io.Serializable;
import java.time.Instant;
import org.hibernate.annotations.SourceType;
import org.hibernate.annotations.UpdateTimestamp;

@Entity
@Table(name = "product_registration")
@IdClass(ProductRegistration.Key.class)
public class ProductRegistration {
    public record Key(String sellerId, String requestKey) implements Serializable {}

    @Id private String sellerId;
    @Id private String requestKey;
    private String fingerprint;
    private String storageKey;

    @Column(name = "response_json", columnDefinition = "text")
    private String response;

    @UpdateTimestamp(source = SourceType.DB)
    private Instant updatedAt;

    protected ProductRegistration() {}

    public boolean matches(String fingerprint) {
        return this.fingerprint.equals(fingerprint);
    }

    public String response() {
        return response;
    }

    public String storageKey() {
        return storageKey;
    }

    public void complete(String response) {
        this.response = response;
    }
}
