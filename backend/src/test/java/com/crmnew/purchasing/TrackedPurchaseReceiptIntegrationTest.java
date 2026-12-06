package com.crmnew.purchasing;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties={
    "spring.datasource.url=jdbc:h2:mem:tracked_purchase_receipt;DB_CLOSE_DELAY=-1",
    "spring.jpa.hibernate.ddl-auto=create-drop",
    "crm.workflow.enabled=false",
    "crm.jwt-secret=tracked-receipt-test-secret-32-bytes-minimum",
    "crm.admin-password=TrackedPurchaseIntegrationPassword"
})
@AutoConfigureMockMvc
class TrackedPurchaseReceiptIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate db;

    @Test void tracesSeveralLotsInOneReceiptAndAtomicallyRejectsMismatches() throws Exception {
        String token=login();
        long lot=product(token,"LOT-SKU","LOT"),plain=product(token,"BULK-SKU","NONE"),other=product(token,"OTHER-SKU","LOT");
        long a=identity(token,lot,"LOT-A"),b=identity(token,lot,"LOT-B"),foreign=identity(token,other,"LOT-X");
        warehouse(token,"LOT-WH",true);
        long order=draft(token,"LOT-ORDER","LOT-WH",List.of(draftLine(lot,5),draftLine(plain,1)));
        post(token,"/api/purchases/"+order+"/receive",null,409);
        String intake="/api/purchases/"+order+"/receipts";
        post(token,intake,receipt("LOT-SHIP",List.of(receiptLine(lot,5,List.of(allocation(a,2),allocation(foreign,3))))),400);
        assertEquals(0,balance(lot,"LOT-WH"));assertEquals(0L,num("select count(*) from crm_stock_trace t join crm_stock_identity i on i.id=t.identity_id where i.product_id=?",lot));
        post(token,intake,receipt("LOT-SHIP",List.of(receiptLine(lot,5,List.of(allocation(a,1),allocation(b,3))))),400);
        var recorded=post(token,intake,receipt("LOT-SHIP",List.of(receiptLine(lot,5,List.of(allocation(a,2),allocation(b,3))),
            Map.of("productId",plain,"quantity",1))),200);
        assertEquals(2,recorded.get("lines").get(0).get("allocations").size());
        assertEquals(5,balance(lot,"LOT-WH"));assertEquals(1,balance(plain,"LOT-WH"));
        assertEquals(2L,num("select count(*) from crm_purchase_receipt_allocation a join crm_purchase_receipt_line l on l.id=a.receipt_line_id where l.product_id=?",lot));
        assertEquals(2L,num("""
            select count(*) from crm_purchase_receipt_allocation a
            join crm_stock_trace t on a.identity_id=t.identity_id and a.movement_id=t.ledger_id
            join crm_purchase_receipt_line l on l.id=a.receipt_line_id where l.product_id=?
            """,lot));
        var retry=post(token,intake,receipt("LOT-SHIP",List.of(Map.of("productId",plain,"quantity",1),
            receiptLine(lot,5,List.of(allocation(b,3),allocation(a,2))))),200);
        assertEquals(recorded.get("id").asLong(),retry.get("id").asLong());
        post(token,intake,receipt("LOT-SHIP",List.of(Map.of("productId",plain,"quantity",1),
            receiptLine(lot,5,List.of(allocation(a,3),allocation(b,2))))),409);
        assertEquals(5,balance(lot,"LOT-WH"));
        post(token,"/api/purchases/"+order+"/returns",Map.of("reference","LOT-RETURN","reason","Test",
            "lines",List.of(Map.of("productId",lot,"quantity",1))),409);
        assertEquals(5,balance(lot,"LOT-WH"));
    }

    @Test void serialIntakeRequiresOneUnitAndARegisteredActiveWarehouse() throws Exception {
        String token=login();
        long serial=product(token,"SER-SKU","SERIAL"), identity=identity(token,serial,"SER-333");
        long inactive=draft(token,"SER-INACTIVE","NO-SUCH",List.of(draftLine(serial,2)));
        post(token,"/api/purchases/"+inactive+"/receipts",
            receipt("SER-ATTEMPT",List.of(receiptLine(serial,1,List.of(allocation(identity,1))))),409);
        warehouse(token,"NO-SUCH",false);
        post(token,"/api/purchases/"+inactive+"/receipts",
            receipt("SER-ATTEMPT",List.of(receiptLine(serial,1,List.of(allocation(identity,1))))),409);
        warehouse(token,"SER-WH",true);
        long order=draft(token,"SER-ORDER","SER-WH",List.of(draftLine(serial,2)));
        String intake="/api/purchases/"+order+"/receipts";
        post(token,intake,receipt("SER-TWO",List.of(receiptLine(serial,2,List.of(allocation(identity,2))))),400);
        post(token,intake,receipt("SER-FIRST",List.of(receiptLine(serial,1,List.of(allocation(identity,1))))),200);
        post(token,intake,receipt("SER-DUP",List.of(receiptLine(serial,1,List.of(allocation(identity,1))))),409);
        assertEquals(1,balance(serial,"SER-WH"));
        mvc.perform(get("/api/purchases/"+order).header("Authorization",token)).andExpect(status().isOk())
            .andExpect(jsonPath("$.order.status").value("PARTIAL")).andExpect(jsonPath("$.lines[0].trackingMode").value("SERIAL"));
    }

    @Test void returnsAgainstOriginalReceiptAndReconcilesSupplierCredit() throws Exception {
        String token=login();
        long lot=product(token,"RET-LOT-SKU","LOT");
        long a=identity(token,lot,"RET-LOT-A"),b=identity(token,lot,"RET-LOT-B");
        warehouse(token,"RET-WH",true);
        long order=draft(token,"RET-ORDER","RET-WH",List.of(draftLine(lot,5)));
        long other=draft(token,"RET-OTHER","RET-WH",List.of(draftLine(lot,1)));
        post(token,"/api/purchases/"+order+"/receipts",receipt("RET-SHIP",
            List.of(receiptLine(lot,5,List.of(allocation(a,2),allocation(b,3))))),200);
        post(token,"/api/purchases/"+other+"/receipts",receipt("RET-OTHER-SHIP",
            List.of(receiptLine(lot,1,List.of(allocation(a,1))))),200);
        String options="/api/purchases/"+order+"/return-options/"+lot;
        var rows=json.readTree(mvc.perform(get(options).header("Authorization",token)).andExpect(status().isOk())
            .andExpect(jsonPath("$.content.length()").value(2))
            .andExpect(jsonPath("$.content[0].receiptReference").value("RET-SHIP"))
            .andReturn().getResponse().getContentAsByteArray()).get("content");
        long first=rows.get(0).get("receiptAllocationId").asLong(),second=rows.get(1).get("receiptAllocationId").asLong();
        long otherSource=json.readTree(mvc.perform(get("/api/purchases/"+other+"/return-options/"+lot).header("Authorization",token))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray())
            .get("content").get(0).get("receiptAllocationId").asLong();
        long firstUnits=rows.get(0).get("remainingQuantity").asLong();
        String returns="/api/purchases/"+order+"/returns";
        post(token,returns,tracedReturn("RET-WRONG",lot,1,otherSource),400);
        post(token,returns,tracedReturn("RET-OVER",lot,firstUnits+1,first),409);
        assertEquals(6,balance(lot,"RET-WH"));
        post(token,"/api/supplier-settlements/"+order,Map.of("reference","RET-PAID","type","PAYMENT","amount",250),200);
        var saved=post(token,returns,tracedReturn("RET-DONE",lot,1,first),200);
        var allocation=saved.get("lines").get(0).get("allocations").get(0);
        assertEquals(first,allocation.get("receiptAllocationId").asLong());
        long in=allocation.get("originalMovementId").asLong(), out=allocation.get("outboundMovementId").asLong();
        assertNotEquals(in,out);
        assertEquals(1L,num("select quantity from crm_purchase_return_allocation where movement_id=?",out));
        assertEquals(-1L,num("select quantity from crm_stock_movement where id=?",out));
        assertEquals(1L,num("select count(*) from crm_stock_trace where ledger_id=? and quantity=-1",out));
        assertEquals(saved,post(token,returns,tracedReturn("RET-DONE",lot,1,first),200));
        post(token,returns,tracedReturn("RET-DONE",lot,1,second),409);
        assertEquals(5,balance(lot,"RET-WH"));
        mvc.perform(get("/api/supplier-settlements/"+order).header("Authorization",token)).andExpect(status().isOk())
            .andExpect(jsonPath("$.supplierCredit").value(50));
        mvc.perform(get(options).header("Authorization",token)).andExpect(status().isOk())
            .andExpect(jsonPath("$.content[0].remainingQuantity").value(firstUnits-1));
    }
    private Map<String,Object> tracedReturn(String reference,long product,long quantity,long receiptSource){
        return Map.of("reference",reference,"reason","Supplier accepted return",
            "lines",List.of(Map.of("productId",product,"quantity",quantity,"allocations",
            List.of(Map.of("receiptAllocationId",receiptSource,"quantity",quantity)))));
    }

    private long product(String token,String sku,String mode) throws Exception {
        long id=post(token,"/api/products",Map.of("name",sku,"sku",sku,"unitCost",50,
                "unitPrice",100,"taxRate",0,"reorderLevel",0,"active",true),201).get("id").asLong();
        if(!mode.equals("NONE"))mvc.perform(put("/api/inventory/tracking/products/"+id+"/mode")
            .header("Authorization",token).contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(Map.of("mode",mode))))
            .andExpect(status().isOk());
        return id;
    }
    private long identity(String token,long product,String code) throws Exception {
        return post(token,"/api/inventory/tracking/products/"+product+"/identities",Map.of("code",code),201).get("id").asLong();
    }
    private void warehouse(String token,String code,boolean active) throws Exception {
        post(token,"/api/warehouses",Map.of("code",code,"name",code,"location","Test city","active",active),201);
    }
    private long draft(String token,String ref,String warehouse,List<?> items)throws Exception {
        long vendor=post(token,"/api/vendors",Map.of("name","Vendor "+ref,"code","V-"+ref),201).get("id").asLong();
        long order=post(token,"/api/purchases",Map.of("reference",ref,"warehouse",warehouse,"vendorId",vendor,"lines",items),201)
            .get("order").get("id").asLong();
        post(token,"/api/purchases/"+order+"/order",null,200);return order;
    }
    private Map<String,Object> draftLine(long product,long quantity){return Map.of("productId",product,"quantity",quantity,"unitCost",50);}
    private Map<String,Object> receiptLine(long product,long quantity,List<?> allocations){return Map.of("productId",product,"quantity",quantity,"allocations",allocations);}
    private Map<String,Object> allocation(long id,long quantity){return Map.of("identityId",id,"quantity",quantity);}
    private Map<String,Object> receipt(String ref,List<?> lines){return Map.of("reference",ref,"lines",lines);}
    private Long num(String sql,Object...args){return db.queryForObject(sql,Long.class,args);}
    private long balance(long product,String warehouse){
        return db.queryForObject("select coalesce(sum(quantity),0) from crm_stock_movement where product_id=? and warehouse=?",Long.class,product,warehouse);
    }

    private String login() throws Exception {
        var response=mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
            .content(json.writeValueAsString(Map.of("username","admin","password","TrackedPurchaseIntegrationPassword"))))
            .andExpect(status().isOk()).andReturn();
        return "Bearer "+json.readTree(response.getResponse().getContentAsByteArray()).get("token").asText();
    }
    private JsonNode post(String token,String path,Object payload,int expected) throws Exception {
        var request=org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(path).header("Authorization",token);
        if(payload!=null)request.contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(payload));
        var response=mvc.perform(request).andExpect(status().is(expected)).andReturn();
        return json.readTree(response.getResponse().getContentAsByteArray());
    }
}
