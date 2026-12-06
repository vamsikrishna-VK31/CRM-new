package com.crmnew.pipeline;

import com.crmnew.contacts.Contact;
import com.crmnew.contacts.ContactRepository;
import com.crmnew.staff.StaffOutcomeLedger;
import jakarta.persistence.EntityManager;
import org.springframework.beans.factory.annotation.Autowired;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
class LeadBoard {
    record Card(Long id, Long version, String name, String company, Contact.Stage stage,
                String assignee, String priority, LocalDate followUp) {
        static Card from(Contact contact) {
            return new Card(contact.id, contact.version, contact.name, contact.company,
                    contact.stage == null ? Contact.Stage.NEW : contact.stage,
                    contact.assignee, contact.priority, contact.followUp);
        }
    }
    record Lane(Contact.Stage stage, long total, List<Card> records) {}
    record Board(List<Lane> lanes) {}

    private final EntityManager entityManager;
    private final ContactRepository contacts;
    @Autowired(required=false) private StaffOutcomeLedger outcomeLedger;

    LeadBoard(EntityManager entityManager, ContactRepository contacts) {
        this.entityManager = entityManager;
        this.contacts = contacts;
    }

    @Transactional(readOnly = true)
    Board read(int pageSize) {
        if (pageSize < 1 || pageSize > 50) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Page size must be between 1 and 50");
        }
        Map<Contact.Stage, Long> totals = new EnumMap<>(Contact.Stage.class);
        for (Object[] row : entityManager.createQuery(
                "select c.stage, count(c) from Contact c where c.kind = :kind group by c.stage", Object[].class)
                .setParameter("kind", Contact.Kind.LEAD).getResultList()) {
            Contact.Stage stage = row[0] == null ? Contact.Stage.NEW : (Contact.Stage) row[0];
            totals.merge(stage, ((Number) row[1]).longValue(), Long::sum);
        }
        return new Board(Arrays.stream(Contact.Stage.values())
                .map(stage -> lane(stage, totals.getOrDefault(stage, 0L), pageSize)).toList());
    }

    private Lane lane(Contact.Stage stage, long total, int pageSize) {
        if (total == 0) return new Lane(stage, 0L, List.of());
        String expression = stage == Contact.Stage.NEW ? "(c.stage = :stage or c.stage is null)" : "c.stage = :stage";
        List<Card> cards = entityManager.createQuery(
                "select c from Contact c where c.kind = :kind and " + expression + " order by c.id desc", Contact.class)
                .setParameter("kind", Contact.Kind.LEAD).setParameter("stage", stage)
                .setMaxResults(pageSize).getResultList().stream().map(Card::from).toList();
        return new Lane(stage, total, cards);
    }

    @Transactional
    Card move(long id, Contact.Stage stage, long version) {
        Contact contact = contacts.lockByIdAndKind(id, Contact.Kind.LEAD)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        if (!Objects.equals(contact.version, version)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Lead has changed; refresh the board");
        }
        Contact.Stage before=contact.stage;
        contact.stage = stage;
        entityManager.flush();
        if(outcomeLedger!=null) outcomeLedger.recordLead(id,before,contact.stage);
        return Card.from(contact);
    }
}
