package com.ceci.claimsworkbenchapi.claims.entity;

import com.ceci.claimsworkbenchapi.auth.entity.UserAccount;
import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

@Entity
@Table(name = "claims")
@Getter
@Setter
@Builder
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class Claim {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "owner_user_id", nullable = false)
    private UserAccount ownerUser;

    @ManyToOne(fetch = FetchType.LAZY, optional = false, cascade = CascadeType.PERSIST)
    @JoinColumn(name = "claimant_id", nullable = false)
    private Claimant claimant;

    @ManyToOne(fetch = FetchType.LAZY, optional = false, cascade = CascadeType.PERSIST)
    @JoinColumn(name = "policy_id", nullable = false)
    private Policy policy;

    @Enumerated(EnumType.STRING)
    @Column(name = "claiming_asset", nullable = false, length = 40)
    private ClaimingAsset claimingAsset;

    @Enumerated(EnumType.STRING)
    @Column(name = "incident_type", nullable = false, length = 40)
    private IncidentType incidentType;

    @Enumerated(EnumType.STRING)
    @Column(name = "incident_inspection_authority", nullable = false, length = 50)
    private InspectionAuthority incidentInspectionAuthority;

    @Column(name = "incident_location", nullable = false, length = 500)
    private String incidentLocation;

    @Enumerated(EnumType.STRING)
    @Column(name = "settlement_type", nullable = false, length = 50)
    private SettlementType settlementType;

    @Column(name = "director_name", nullable = false, length = 150)
    private String directorName;

    @Column(name = "director_email", nullable = false, length = 255)
    private String directorEmail;

    @Column(name = "claim_adjuster_name", nullable = false, length = 150)
    private String claimAdjusterName;

    @Column(name = "claim_adjuster_email", nullable = false, length = 255)
    private String claimAdjusterEmail;

    @Column(name = "estimated_total_repair_costs", nullable = false, precision = 15, scale = 2)
    private BigDecimal estimatedTotalRepairCosts;

    @Column(name = "total_insured_sum", nullable = false, precision = 15, scale = 2)
    private BigDecimal totalInsuredSum;

    @Column(name = "partner_repair_company", nullable = false, length = 200)
    private String partnerRepairCompany;

    @Column(name = "repair_contact_name", nullable = false, length = 150)
    private String repairContactName;

    @Column(name = "repair_contact_number", nullable = false, length = 40)
    private String repairContactNumber;

    @Column(name = "repair_contact_email", nullable = false, length = 255)
    private String repairContactEmail;

    @Column(name = "repair_company_full_address", nullable = false, length = 500)
    private String repairCompanyFullAddress;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 40)
    private ClaimStatus status;

    @Column(name = "denial_reason", length = 500)
    private String denialReason;

    @Column(name = "rejection_comment", length = 2000)
    private String rejectionComment;

    @Version
    @Column(name = "version", nullable = false)
    private Long version;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @PrePersist
    void onCreate() {
        Instant now = Instant.now();
        if (createdAt == null) {
            createdAt = now;
        }
        if (updatedAt == null) {
            updatedAt = now;
        }
        if (status == null) {
            status = ClaimStatus.SUBMITTED;
        }
    }

    @PreUpdate
    void onUpdate() {
        updatedAt = Instant.now();
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof Claim other)) return false;
        return id != null && Objects.equals(id, other.id);
    }

    @Override
    public int hashCode() {
        return getClass().hashCode();
    }
}
