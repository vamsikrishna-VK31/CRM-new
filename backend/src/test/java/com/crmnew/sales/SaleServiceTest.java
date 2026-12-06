package com.crmnew.sales;
import com.crmnew.catalog.*;
import com.crmnew.contacts.*;
import com.crmnew.tracking.StockTrackingService;
import java.math.BigDecimal;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
class SaleServiceTest {
 @Test void refusesOverpayment(){var sales=mock(SaleRepository.class);var payments=mock(PaymentRepository.class);Sale s=new Sale();s.total=new BigDecimal("100.00");s.paid=new BigDecimal("80.00");when(sales.lockById(1L)).thenReturn(Optional.of(s));var service=new SaleService(sales,payments,mock(ProductRepository.class),mock(ContactRepository.class),mock(CatalogService.class),mock(StockTrackingService.class));assertEquals(409,assertThrows(ResponseStatusException.class,()->service.pay(1L,new SaleService.PaymentInput("P1",new BigDecimal("21.00"),Payment.Method.CASH),"admin")).getStatusCode().value());verify(payments,never()).saveAndFlush(any());}
 @Test void recordsPartialPayment(){var sales=mock(SaleRepository.class);var payments=mock(PaymentRepository.class);Sale s=new Sale();s.total=new BigDecimal("100.00");s.paid=new BigDecimal("0.00");when(sales.lockById(1L)).thenReturn(Optional.of(s));var service=new SaleService(sales,payments,mock(ProductRepository.class),mock(ContactRepository.class),mock(CatalogService.class),mock(StockTrackingService.class));service.pay(1L,new SaleService.PaymentInput("P1",new BigDecimal("40.00"),Payment.Method.CASH),"admin");assertEquals(new BigDecimal("40.00"),s.paid);verify(payments).saveAndFlush(any(Payment.class));}
}
