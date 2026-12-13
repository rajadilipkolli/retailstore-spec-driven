package com.example.retailstore.performance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.example.retailstore.alerts.LowStockAlert;
import com.example.retailstore.alerts.LowStockAlertService;
import com.example.retailstore.catalog.ProductService;
import com.example.retailstore.security.AccountApprovalService;
import com.example.retailstore.security.AccountService;
import com.example.retailstore.stock.StockService;
import com.example.retailstore.suppliers.SupplierService;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

@ExtendWith(MockitoExtension.class)
class PerformanceActionControllerTest {

    @Mock
    private AccountService accountService;

    @Mock
    private PerformanceMailAudit mailAudit;

    @Mock
    private AccountApprovalService approvalService;

    @Mock
    private ProductService productService;

    @Mock
    private StockService stockService;

    @Mock
    private SupplierService supplierService;

    @Mock
    private LowStockAlertService alertService;

    private PerformanceActionController controller;

    @BeforeEach
    void setUp() {
        controller = new PerformanceActionController(
                "runner-token",
                accountService,
                mailAudit,
                approvalService,
                productService,
                stockService,
                supplierService,
                alertService);
    }

    @Test
    void reviewsDifferentAlertsConcurrently() throws Exception {
        LowStockAlert first = alert(1L, false);
        LowStockAlert second = alert(2L, false);
        when(alertService.history()).thenReturn(List.of(first, second));
        when(alertService.findById(1L)).thenReturn(first);
        when(alertService.findById(2L)).thenReturn(second);
        when(alertService.acknowledge(1L)).thenReturn(alert(1L, true));
        CountDownLatch reviewingSecond = new CountDownLatch(1);
        CountDownLatch releaseSecond = new CountDownLatch(1);
        when(alertService.acknowledge(2L)).thenAnswer(invocation -> {
            reviewingSecond.countDown();
            assertThat(releaseSecond.await(10, TimeUnit.SECONDS)).isTrue();
            return alert(2L, true);
        });

        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var blocked = executor.submit(() -> controller.reviewAlert("runner-token"));
            try {
                assertThat(reviewingSecond.await(5, TimeUnit.SECONDS)).isTrue();
                var independent = executor.submit(() -> controller.reviewAlert("runner-token"));
                assertThat(independent.get(5, TimeUnit.SECONDS))
                        .containsEntry("alertId", 1L)
                        .containsEntry("acknowledged", true);
            } finally {
                releaseSecond.countDown();
            }
            assertThat(blocked.get(5, TimeUnit.SECONDS))
                    .containsEntry("alertId", 2L)
                    .containsEntry("acknowledged", true);
        }
    }

    @Test
    void reloadsAcknowledgementInsteadOfUsingStaleHistory() {
        when(alertService.history()).thenReturn(List.of(alert(1L, false)));
        when(alertService.findById(1L)).thenReturn(alert(1L, true));
        when(alertService.reopen(1L)).thenReturn(alert(1L, false));

        assertThat(controller.reviewAlert("runner-token"))
                .containsEntry("alertId", 1L)
                .containsEntry("acknowledged", false);
        verify(alertService).reopen(1L);
    }

    @Test
    void concurrentReviewsOfSameAlertReloadAfterPreviousMutation() throws Exception {
        LowStockAlert initial = alert(1L, false);
        LowStockAlert acknowledged = alert(1L, true);
        when(alertService.history()).thenReturn(List.of(initial));
        when(alertService.findById(1L)).thenReturn(initial, acknowledged);
        CountDownLatch reviewing = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        when(alertService.acknowledge(1L)).thenAnswer(invocation -> {
            reviewing.countDown();
            assertThat(release.await(10, TimeUnit.SECONDS)).isTrue();
            return acknowledged;
        });
        when(alertService.reopen(1L)).thenReturn(initial);

        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var first = executor.submit(() -> controller.reviewAlert("runner-token"));
            try {
                assertThat(reviewing.await(5, TimeUnit.SECONDS)).isTrue();
                CountDownLatch selecting = new CountDownLatch(1);
                when(alertService.history()).thenAnswer(invocation -> {
                    selecting.countDown();
                    return List.of(initial);
                });
                var second = executor.submit(() -> controller.reviewAlert("runner-token"));
                assertThat(selecting.await(5, TimeUnit.SECONDS)).isTrue();
                assertThatThrownBy(() -> second.get(200, TimeUnit.MILLISECONDS)).isInstanceOf(TimeoutException.class);
                verify(alertService).findById(1L);
                release.countDown();
                assertThat(second.get(5, TimeUnit.SECONDS)).containsEntry("acknowledged", false);
            } finally {
                release.countDown();
            }
            assertThat(first.get(5, TimeUnit.SECONDS)).containsEntry("acknowledged", true);
        }
    }

    private static LowStockAlert alert(long id, boolean acknowledged) {
        LowStockAlert alert = new LowStockAlert(id, Instant.now());
        ReflectionTestUtils.setField(alert, "id", id);
        ReflectionTestUtils.setField(alert, "acknowledged", acknowledged);
        return alert;
    }
}
