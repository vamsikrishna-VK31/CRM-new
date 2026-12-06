package com.crmnew.search;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.*;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Transactional;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties={
    "spring.datasource.url=jdbc:h2:mem:search_tests;DB_CLOSE_DELAY=-1",
    "spring.jpa.hibernate.ddl-auto=create-drop",
    "crm.jwt-secret=search-test-secret-32-bytes-only-do-not-use",
    "crm.admin-password=SearchIntegrationTestPassword"
})
@AutoConfigureMockMvc
@Transactional
class GlobalSearchIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;

    @Test void requiresAuth() throws Exception {
        mvc.perform(get("/api/search").param("q","desk")).andExpect(status().isUnauthorized());
    }

    @Test void matchesDataThroughReadPermissionMatrix() throws Exception {
        String admin=login("admin","SearchIntegrationTestPassword");
        var customer=create(admin,"/api/customers",Map.of("name","Search-Matrix Customer","email","notlisted@example.test","phone","999888777"));
        create(admin,"/api/leads",Map.of("name","Search-Matrix Lead","stage","NEW","notes","unlistednotes"));
        var product=create(admin,"/api/products",Map.of("sku","SEARCH-MATRIX-01","name","Desk","unitPrice",100,
            "unitCost",70,"taxRate",10,"reorderLevel",0,"active",true));
        create(admin,"/api/inventory/movements",Map.of("productId",product.get("id").asLong(),"warehouse","MAIN",
            "quantity",3,"direction","IN","reference","initial"));
        create(admin,"/api/vendors",Map.of("code","SEARCH-MATRIX-V","name","Distributor","phone","111222333"));
        var sale=create(admin,"/api/sales",Map.of("reference","SEARCH-MATRIX-S","customerId",customer.get("id").asLong(),
            "productId",product.get("id").asLong(),"warehouse","MAIN","quantity",1));
        create(admin,"/api/invoices",Map.of("saleId",sale.get("id").asLong()));
        var all=Set.of("LEAD","CUSTOMER","PRODUCT","SALE","INVOICE","VENDOR");
        assertEquals(all,kinds(find(admin,"search-matrix")));
        for(String omitted:List.of("notlisted@example.test","999888777","111222333","unlistednotes"))
            assertTrue(find(admin,omitted).path("results").isEmpty());

        Map<String,Set<String>> expectations=Map.of(
            "BUSINESS_OWNER",all,
            "MANAGER",all,
            "SALES_EXECUTIVE",Set.of("LEAD","CUSTOMER","PRODUCT","SALE"),
            "INVENTORY_MANAGER",Set.of("PRODUCT","VENDOR"),
            "ACCOUNTANT",Set.of("PRODUCT","SALE","INVOICE"));
        String password="DemoSearchPasswordLong";
        for(var e:expectations.entrySet()){
            String name="search-"+e.getKey().toLowerCase(Locale.ROOT);
            create(admin,"/api/admin/accounts",Map.of("username",name,"password",password,"role",e.getKey()));
            assertEquals(e.getValue(),kinds(find(login(name,password),"search-matrix")),name);
        }
    }

    @Test void boundsResultsAndMatchesWildcardCharactersLiterally() throws Exception {
        String token=login("admin","SearchIntegrationTestPassword");
        for(int i=0;i<7;i++)create(token,"/api/customers",Map.of("name","Common "+i,"company","Desk Market"));
        create(token,"/api/customers",Map.of("name","Literal%_!"));
        create(token,"/api/customers",Map.of("name","Literalxx!"));
        JsonNode results=find(token,"Common").path("results");
        assertEquals(5,results.size());
        assertEquals("Common 0",results.get(0).path("label").asText());
        JsonNode literal=find(token,"Literal%_!").path("results");
        assertEquals(1,literal.size());
        assertEquals("Literal%_!",literal.get(0).path("label").asText());
        mvc.perform(get("/api/search").param("q","a").header("Authorization",token)).andExpect(status().isBadRequest());
        mvc.perform(get("/api/search").param("q","a".repeat(81)).header("Authorization",token)).andExpect(status().isBadRequest());
    }
    private JsonNode find(String token,String term) throws Exception {
        return body(mvc.perform(get("/api/search").param("q",term).header("Authorization",token))
            .andExpect(status().isOk()).andExpect(header().string("Cache-Control","no-store")).andReturn());
    }
    private static Set<String> kinds(JsonNode response){
        Set<String> result=new HashSet<>();
        response.path("results").forEach(r->result.add(r.path("kind").asText()));
        return result;
    }
    private JsonNode create(String token,String path,Map<String,?> data) throws Exception {
        return body(mvc.perform(json(post(path),data).header("Authorization",token)).andExpect(status().isCreated()).andReturn());
    }
    private String login(String name,String password) throws Exception {
        return "Bearer "+body(mvc.perform(json(post("/api/auth/login"),Map.of("username",name,"password",password)))
            .andExpect(status().isOk()).andReturn()).path("token").asText();
    }
    private MockHttpServletRequestBuilder json(MockHttpServletRequestBuilder req,Map<String,?> data) throws Exception {
        return req.contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(data));
    }
    private JsonNode body(MvcResult r) throws Exception{return mapper.readTree(r.getResponse().getContentAsByteArray());}
}
