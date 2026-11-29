package com.sakhtyar.assembly.api;

import com.sakhtyar.assembly.application.AssemblyService;
import com.sakhtyar.assembly.domain.CostEstimateEntity;
import com.sakhtyar.assembly.domain.CostEstimateRepository;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.SliceImpl;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class Phase19CWorkspaceControllerTest {
    @Test void decimalStringsDoNotLosePrecision() {
        assertEquals("999999999999999999.99", AssemblyWorkspaceController.decimal(new BigDecimal("999999999999999999.99")));
        assertEquals("0.000001", AssemblyWorkspaceController.decimal(new BigDecimal("0.000001")));
    }
    @Test void paginationIsBounded() {
        assertEquals(PageRequest.of(2,20), AssemblyWorkspaceController.pageRequest(2,20));
        assertThrows(IllegalArgumentException.class, () -> AssemblyWorkspaceController.pageRequest(-1,20));
        assertThrows(IllegalArgumentException.class, () -> AssemblyWorkspaceController.pageRequest(0,101));
        assertThrows(IllegalArgumentException.class, () -> AssemblyWorkspaceController.pageRequest(0,0));
        assertThrows(IllegalArgumentException.class, () -> AssemblyWorkspaceController.pageRequest(10001,20));
    }
    @Test void historyChecksParentBeforeReadingAndDoesNotLoadLines() {
        var service = mock(AssemblyService.class);
        var repo = mock(CostEstimateRepository.class);
        var controller = new AssemblyWorkspaceController(service, repo);
        var assembly = UUID.randomUUID();
        when(repo.findByAssemblyIdOrderByCalculatedAtDescIdDesc(assembly, PageRequest.of(0,20)))
                .thenReturn(new SliceImpl<CostEstimateEntity>(List.of(), PageRequest.of(0,20), false));
        assertTrue(controller.history(assembly,0,20).items().isEmpty());
        var order = inOrder(service,repo);
        order.verify(service).getAssembly(assembly);
        order.verify(repo).findByAssemblyIdOrderByCalculatedAtDescIdDesc(assembly,PageRequest.of(0,20));
        verifyNoMoreInteractions(service,repo);
    }
    @Test void parentFailureStopsHistoryQuery() {
        var service = mock(AssemblyService.class);
        var repo = mock(CostEstimateRepository.class);
        var id = UUID.randomUUID();
        when(service.getAssembly(id)).thenThrow(new IllegalArgumentException("not visible"));
        assertThrows(IllegalArgumentException.class, () -> new AssemblyWorkspaceController(service,repo).history(id,0,20));
        verifyNoInteractions(repo);
    }
    @Test void exactUsesStoredResponseAndPreservesEvidence() {
        var service = mock(AssemblyService.class);
        var repo = mock(CostEstimateRepository.class);
        var id = UUID.randomUUID(); var assembly = UUID.randomUUID(); var aggregate = UUID.randomUUID();
        var line = new AssemblyDtos.EstimateLineResponse(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), null,
                aggregate, new BigDecimal("1.000000"), BigDecimal.ZERO, BigDecimal.ONE, "KG",
                new BigDecimal("999999999999999999.99"), new BigDecimal("999999999999999999.99"),
                com.sakhtyar.assembly.domain.PriceBasis.MEDIAN, 3, Instant.EPOCH, Instant.EPOCH);
        when(service.estimate(id)).thenReturn(new AssemblyDtos.EstimateResponse(id, assembly, BigDecimal.ONE, "KG",
                com.sakhtyar.material.domain.MaterialPriceType.RETAIL,"IRR",null,null,BigDecimal.ONE,
                new BigDecimal("999999999999999999.99"),"2.0",com.sakhtyar.assembly.domain.CostEstimateStatus.CALCULATED,
                "test",Instant.EPOCH,List.of(line)));
        var detail = new AssemblyWorkspaceController(service,repo).exact(id);
        assertEquals("999999999999999999.99",detail.summary().totalCost());
        assertEquals("999999999999999999.99",detail.lines().getFirst().lineTotal());
        assertEquals(aggregate, detail.lines().getFirst().aggregateId());
        verifyNoInteractions(repo);
    }
}
