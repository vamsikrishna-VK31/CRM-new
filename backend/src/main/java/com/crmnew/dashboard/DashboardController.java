package com.crmnew.dashboard;
import com.crmnew.contacts.*;
import java.util.Map;
import org.springframework.web.bind.annotation.*;
@RestController @RequestMapping("/api/dashboard")
public class DashboardController {
 private final ContactRepository contacts;
 public DashboardController(ContactRepository contacts){this.contacts=contacts;}
 @GetMapping public Map<String,Long> summary(){return Map.of("totalLeads",contacts.countByKind(Contact.Kind.LEAD),"totalCustomers",contacts.countByKind(Contact.Kind.CUSTOMER));}
}
