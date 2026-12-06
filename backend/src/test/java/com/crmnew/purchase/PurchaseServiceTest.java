package com.crmnew.purchase;
import com.crmnew.catalog.*;
import java.math.BigDecimal;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
class PurchaseServiceTest {
 @Test void preventsDuplicateReceipt(){var repo=mock(PurchaseRepository.class);var catalog=mock(CatalogService.class);var p=new Purchase();p.status=Purchase.Status.RECEIVED;when(repo.lockById(1L)).thenReturn(Optional.of(p));var service=new PurchaseService(mock(VendorRepository.class),repo,mock(VendorPaymentRepository.class),mock(ProductRepository.class),catalog);assertEquals(409,assertThrows(ResponseStatusException.class,()->service.receive(1L,"admin")).getStatusCode().value());verifyNoInteractions(catalog);}
 @Test void refusesOverpayment(){var repo=mock(PurchaseRepository.class);var payments=mock(VendorPaymentRepository.class);var p=new Purchase();p.status=Purchase.Status.RECEIVED;p.total=new BigDecimal("100.00");p.paid=new BigDecimal("80.00");when(repo.lockById(1L)).thenReturn(Optional.of(p));var service=new PurchaseService(mock(VendorRepository.class),repo,payments,mock(ProductRepository.class),mock(CatalogService.class));assertEquals(409,assertThrows(ResponseStatusException.class,()->service.pay(1L,new PurchaseService.PayInput("P",new BigDecimal("21.00"),VendorPayment.Method.UPI),"admin")).getStatusCode().value());verifyNoInteractions(payments);}
}
