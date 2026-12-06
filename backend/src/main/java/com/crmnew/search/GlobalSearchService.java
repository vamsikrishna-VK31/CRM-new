package com.crmnew.search;

import com.crmnew.contacts.Contact;
import jakarta.persistence.EntityManager;
import jakarta.persistence.TypedQuery;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
class GlobalSearchService {
    private static final String ADMIN="SCOPE_super_admin", OWNER="SCOPE_business_owner", MANAGER="SCOPE_manager",
        SALES="SCOPE_sales_executive", INVENTORY="SCOPE_inventory_manager", ACCOUNTANT="SCOPE_accountant";
    private static final int LIMIT=5;

    public record Result(Long id,String kind,String workspace,String label,String description) {}
    public record Response(List<Result> results,int perWorkspaceLimit) {}

    // Mirrors the read permissions in SecurityConfig. Search queries only the visible source columns.
    private enum Domain {
        LEAD("Leads","select c.id,c.name,c.company from Contact c where c.kind=:kind and ",
            "c.name","c.company","c.id",Contact.Kind.LEAD,ADMIN,OWNER,MANAGER,SALES),
        CUSTOMER("Customers","select c.id,c.name,c.company from Contact c where c.kind=:kind and ",
            "c.name","c.company","c.id",Contact.Kind.CUSTOMER,ADMIN,OWNER,MANAGER,SALES),
        PRODUCT("Products","select p.id,p.name,p.sku from Product p where ",
            "p.name","p.sku","p.id",null,ADMIN,OWNER,MANAGER,SALES,INVENTORY,ACCOUNTANT),
        SALE("Sales","select s.id,s.reference,s.warehouse from Sale s where ",
            "s.reference",null,"s.id",null,ADMIN,OWNER,MANAGER,SALES,ACCOUNTANT),
        INVOICE("Invoices","select i.id,i.number,i.saleReference from Invoice i where ",
            "i.number","i.saleReference","i.id",null,ADMIN,OWNER,MANAGER,ACCOUNTANT),
        VENDOR("Purchases","select v.id,v.name,v.code from Vendor v where ",
            "v.name","v.code","v.id",null,ADMIN,OWNER,MANAGER,INVENTORY);

        final String workspace,hql;
        final Contact.Kind kind;
        final Set<String> allow;
        Domain(String workspace,String head,String primary,String secondary,String id,Contact.Kind kind,String... scopes){
            this.workspace=workspace;this.kind=kind;this.allow=Set.of(scopes);
            String searchable="lower("+primary+") like :contains escape '!'";
            if(secondary!=null) searchable+=" or lower("+secondary+") like :contains escape '!'";
            this.hql=head+"("+searchable+") order by case when lower("+primary+") like :prefix escape '!' then 0 else 1 end,lower("+primary+"),"+id;
        }
    }

    private final EntityManager db;
    GlobalSearchService(EntityManager db){this.db=db;}

    @Transactional(readOnly=true)
    public Response search(String input,Authentication actor){
        if(input==null || input.length()>160)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Search must have 2 to 80 characters");
        if(input.codePoints().anyMatch(Character::isISOControl))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Search contains an invalid character");
        String cleaned=input.strip();
        int size=cleaned.codePointCount(0,cleaned.length());
        if(size<2||size>80) throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Search must have 2 to 80 characters");
        Set<String> scopes=new HashSet<>();
        if(actor!=null) actor.getAuthorities().forEach(a->scopes.add(a.getAuthority()));
        List<Result> matches=new ArrayList<>();
        String term=escape(cleaned.toLowerCase(Locale.ROOT));
        for(Domain d:Domain.values()){
            if(Collections.disjoint(d.allow,scopes))continue;
            TypedQuery<Object[]> q=db.createQuery(d.hql,Object[].class)
                .setParameter("contains","%"+term+"%").setParameter("prefix",term+"%").setMaxResults(LIMIT);
            if(d.kind!=null) q.setParameter("kind",d.kind);
            q.setHint("jakarta.persistence.query.timeout",1500);
            q.getResultList().forEach(row->matches.add(new Result((Long)row[0],d.name(),d.workspace,
                (String)row[1],(String)row[2])));
        }
        return new Response(List.copyOf(matches),LIMIT);
    }
    private static String escape(String s){return s.replace("!","!!").replace("%","!%").replace("_","!_");}
}
