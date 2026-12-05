package com.crmnew.dashboard;
import com.crmnew.contacts.*;
import com.crmnew.catalog.ProductRepository;
import java.util.Map;
import org.springframework.web.bind.annotation.*;
@RestController @RequestMapping("/api/dashboard")
public class DashboardController {
 private final ContactRepository contacts;
 private final ProductRepository products;
 public DashboardController(ContactRepository contacts,ProductRepository products){this.contacts=contacts;this.products=products;}
 @GetMapping public Map<String,Long> summary(){return Map.of("totalLeads",contacts.countByKind(Contact.Kind.LEAD),"totalCustomers",contacts.countByKind(Contact.Kind.CUSTOMER),"activeProducts",products.countByActiveTrue());}
}
