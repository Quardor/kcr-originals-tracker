package ru.quard0r.kcrbackend.clients.dto;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import java.util.List;
import ru.quard0r.kcrbackend.clients.model.ClientType;
import ru.quard0r.kcrbackend.snapshots.model.DynamicsCategory;

public record WorklistFilterRequest(
        String search,
        ClientType clientType,
        Boolean hasDebt,

        @DecimalMin(value = "0.0", message = "minDebt must be >= 0")
        Integer minDebt,

        @DecimalMin(value = "0.0", message = "minUntransferredPercent must be >= 0")
        @DecimalMax(value = "100.0", message = "minUntransferredPercent must be <= 100")
        Double minUntransferredPercent,

        @DecimalMin(value = "0.0", message = "maxUntransferredPercent must be >= 0")
        @DecimalMax(value = "100.0", message = "maxUntransferredPercent must be <= 100")
        Double maxUntransferredPercent,

        Boolean lowDynamics,
        DynamicsCategory dynamicsCategory,
        List<Long> clientIds,
        List<ClientType> clientTypes,
        List<ClientType> excludeClientTypes,
        List<DynamicsCategory> dynamicsCategories,
        Boolean inWork,
        Boolean assigned,
        Boolean nextContactOverdue,
        Boolean hadUntransferredDocuments) {}
