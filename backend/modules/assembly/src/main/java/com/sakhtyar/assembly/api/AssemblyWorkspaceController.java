package com.sakhtyar.assembly.api;

import com.sakhtyar.assembly.application.AssemblyService;
import com.sakhtyar.assembly.domain.CostEstimateRepository;
import com.sakhtyar.assembly.domain.CostEstimateEntity;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import org.springframework.data.domain.PageRequest;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

/** Additive read-only UI contract. Existing RBAC, datasource and RLS remain authoritative. */
@RestController
@RequestMapping("/api/v1/assemblies")
public class AssemblyWorkspaceController {
    private final AssemblyService service;
    private final CostEstimateRepository estimates;
    public AssemblyWorkspaceController(AssemblyService service, CostEstimateRepository estimates) {
        this.service = service;
        this.estimates = estimates;
    }
    public record Summary(UUID id, UUID assemblyId, String requestedQuantity, String outputUnitCode,
            String priceType, String currencyCode, String province, String city, String unitCost,
            String totalCost, String algorithmVersion, String status, String calculatedBy, String calculatedAt) {
        static Summary from(CostEstimateEntity e) {
            return new Summary(e.getId(), e.getAssemblyId(), decimal(e.getRequestedQuantity()), e.getOutputUnitCode(),
                    e.getPriceType().name(), e.getCurrencyCode(), e.getProvince(), e.getCity(), decimal(e.getUnitCost()),
                    decimal(e.getTotalCost()), e.getAlgorithmVersion(), e.getStatus().name(), e.getCalculatedBy(), e.getCalculatedAt().toString());
        }
        static Summary from(AssemblyDtos.EstimateResponse e) {
            return new Summary(e.id(), e.assemblyId(), decimal(e.requestedQuantity()), e.outputUnitCode(),
                    e.priceType().name(), e.currencyCode(), e.province(), e.city(), decimal(e.unitCost()),
                    decimal(e.totalCost()), e.algorithmVersion(), e.status().name(), e.calculatedBy(), e.calculatedAt().toString());
        }
    }
    public record Line(UUID id, UUID assemblyComponentId, UUID materialItemId, UUID variantId, UUID aggregateId,
            String baseQuantity, String wasteFactor, String effectiveQuantity, String unitCode, String unitPrice,
            String lineTotal, String priceBasis, int sourceSampleCount, String sourcePeriodStart, String sourcePeriodEnd) {
        static Line from(AssemblyDtos.EstimateLineResponse e) {
            return new Line(e.id(), e.assemblyComponentId(), e.materialItemId(), e.variantId(), e.aggregateId(),
                    decimal(e.baseQuantity()), decimal(e.wasteFactor()), decimal(e.effectiveQuantity()), e.unitCode(),
                    decimal(e.unitPrice()), decimal(e.lineTotal()), e.priceBasis().name(), e.sourceSampleCount(),
                    e.sourcePeriodStart() == null ? null : e.sourcePeriodStart().toString(),
                    e.sourcePeriodEnd() == null ? null : e.sourcePeriodEnd().toString());
        }
    }
    public record EstimatePage(List<Summary> items, int page, boolean hasNext) {}
    public record Detail(Summary summary, List<Line> lines) {}
    static String decimal(BigDecimal value) { return value.toPlainString(); }
    static PageRequest pageRequest(int page, int size) {
        if (page < 0 || page > 10000 || size < 1 || size > 100)
            throw new IllegalArgumentException("Invalid estimate page.");
        return PageRequest.of(page, size);
    }
    @GetMapping("/{id}/estimate-history")
    @Transactional(readOnly = true)
    public EstimatePage history(@PathVariable UUID id, @RequestParam(defaultValue="0") int page,
                                @RequestParam(defaultValue="20") int size) {
        var request = pageRequest(page, size);
        service.getAssembly(id);
        var slice = estimates.findByAssemblyIdOrderByCalculatedAtDescIdDesc(id, request);
        return new EstimatePage(slice.getContent().stream().map(Summary::from).toList(), page, slice.hasNext());
    }
    @GetMapping("/estimates/{id}/exact")
    public Detail exact(@PathVariable UUID id) {
        var e = service.estimate(id);
        return new Detail(Summary.from(e), e.lines().stream().map(Line::from).toList());
    }
}
