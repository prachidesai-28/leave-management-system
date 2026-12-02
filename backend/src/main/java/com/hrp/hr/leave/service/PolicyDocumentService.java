package com.hrp.hr.leave.service;

import com.hrp.hr.leave.domain.PolicyDocument;
import com.hrp.hr.leave.domain.PolicyDocumentRepository;
import com.hrp.hr.leave.domain.PolicyDocumentSection;
import com.hrp.platform.audit.AuditService;
import com.hrp.platform.common.ApiException;
import com.hrp.platform.security.CurrentUser;
import com.hrp.platform.security.CurrentUserProvider;
import com.hrp.platform.security.Permissions;
import jakarta.persistence.EntityManager;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDate;
import java.util.*;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Versioned policy documents and lexical retrieval over their sections (the "R" in policy RAG).
 * Retrieval is deterministic BM25-style scoring; a vector index can replace it behind the same method.
 */
@Service
public class PolicyDocumentService {

    private static final Pattern TOKEN = Pattern.compile("[^a-z0-9]+");
    private static final Set<String> STOP = Set.of("the", "a", "an", "and", "or", "of", "to", "in", "is", "are", "for", "on", "my",
            "i", "can", "do", "does", "how", "what", "when", "be", "it", "if", "with", "this", "that", "by", "at", "as", "much", "many",
            "you", "your", "me", "we", "will", "should", "about", "any", "there");
    private static final Map<String, String> SYNONYMS = Map.of(
            "el", "earned", "cl", "casual", "sl", "sick", "medical", "sick", "pto", "earned", "vacation", "earned",
            "certificate", "document", "documents", "document", "accrue", "accrual", "accrues", "accrual");

    private final PolicyDocumentRepository documents;
    private final AuditService audit;
    private final EntityManager em;
    private final Clock clock;

    public PolicyDocumentService(PolicyDocumentRepository documents, AuditService audit, EntityManager em, Clock clock) {
        this.documents = documents;
        this.audit = audit;
        this.em = em;
        this.clock = clock;
    }

    public record SectionHit(UUID documentId, String documentTitle, String versionLabel, LocalDate effectiveFrom, String anchor,
                             String heading, String body, double score) {}

    @Transactional(readOnly = true)
    public List<PolicyDocument> list(CurrentUser user) {
        boolean manage = user.has(Permissions.LEAVE_CONFIG_MANAGE);
        return documents.findByOrganizationIdOrderByCreatedAtDesc(user.organizationId()).stream()
                .filter(d -> manage || d.getStatus() == PolicyDocument.Status.PUBLISHED).toList();
    }

    @Transactional(readOnly = true)
    public PolicyDocument get(CurrentUser user, UUID id) {
        PolicyDocument d = documents.findByIdAndOrganizationId(id, user.organizationId()).orElseThrow(() -> ApiException.notFound("Policy document"));
        if (d.getStatus() != PolicyDocument.Status.PUBLISHED && !user.has(Permissions.LEAVE_CONFIG_MANAGE)) throw ApiException.notFound("Policy document");
        return d;
    }

    @Transactional
    public PolicyDocument create(CurrentUser user, String title, String versionLabel, LocalDate effectiveFrom, String markdown) {
        CurrentUserProvider.require(user, Permissions.LEAVE_CONFIG_MANAGE);
        PolicyDocument d = new PolicyDocument(user.organizationId(), title.trim(), versionLabel.trim(), effectiveFrom, user.userId());
        documents.save(d);
        d.replaceSections(parse(d.getId(), markdown));
        documents.save(d);
        audit.record(user, "leave.policy_document.created", "policy_document", d.getId(), Map.of("title", d.getTitle(), "version", d.getVersionLabel()));
        return d;
    }

    @Transactional
    public PolicyDocument update(CurrentUser user, UUID id, String title, String versionLabel, LocalDate effectiveFrom, String markdown) {
        CurrentUserProvider.require(user, Permissions.LEAVE_CONFIG_MANAGE);
        PolicyDocument d = documents.findByIdAndOrganizationId(id, user.organizationId()).orElseThrow(() -> ApiException.notFound("Policy document"));
        if (d.getStatus() != PolicyDocument.Status.DRAFT) {
            throw ApiException.conflict("DOCUMENT_PUBLISHED", "Published documents are immutable; create a new version instead");
        }
        d.updateMeta(title.trim(), versionLabel.trim(), effectiveFrom);
        d.replaceSections(List.of());
        documents.saveAndFlush(d);
        d.replaceSections(parse(d.getId(), markdown));
        documents.save(d);
        audit.record(user, "leave.policy_document.updated", "policy_document", id, Map.of());
        return d;
    }

    /** Publishes a draft and archives earlier published versions with the same title. */
    @Transactional
    public PolicyDocument publish(CurrentUser user, UUID id) {
        CurrentUserProvider.require(user, Permissions.LEAVE_CONFIG_MANAGE);
        PolicyDocument d = documents.findByIdAndOrganizationId(id, user.organizationId()).orElseThrow(() -> ApiException.notFound("Policy document"));
        if (d.getStatus() != PolicyDocument.Status.DRAFT) throw ApiException.conflict("NOT_A_DRAFT", "Only drafts can be published");
        if (d.getSections().isEmpty()) throw ApiException.unprocessable("EMPTY_DOCUMENT", "Add at least one '## ' section before publishing");
        for (PolicyDocument other : documents.findByOrganizationIdAndStatus(user.organizationId(), PolicyDocument.Status.PUBLISHED)) {
            if (other.getTitle().equalsIgnoreCase(d.getTitle())) {
                other.archive();
                documents.save(other);
            }
        }
        d.publish(clock.instant());
        documents.save(d);
        audit.record(user, "leave.policy_document.published", "policy_document", id, Map.of("version", d.getVersionLabel()));
        return d;
    }

    /** Retrieves the most relevant published policy sections for a question. */
    @Transactional(readOnly = true)
    public List<SectionHit> search(UUID orgId, String query, int limit) {
        List<PolicyDocument> published = documents.findByOrganizationIdAndStatus(orgId, PolicyDocument.Status.PUBLISHED);
        List<String> q = tokens(query);
        if (q.isEmpty() || published.isEmpty()) return List.of();
        record Doc(PolicyDocument doc, PolicyDocumentSection section, List<String> terms) {}
        List<Doc> corpus = new ArrayList<>();
        for (PolicyDocument d : published) {
            for (PolicyDocumentSection s : d.getSections()) {
                List<String> terms = tokens(s.getHeading() + " " + s.getHeading() + " " + s.getBody());
                corpus.add(new Doc(d, s, terms));
            }
        }
        double avgLen = corpus.stream().mapToInt(c -> c.terms().size()).average().orElse(1);
        Map<String, Long> df = new HashMap<>();
        for (Doc c : corpus) new HashSet<>(c.terms()).forEach(t -> df.merge(t, 1L, Long::sum));
        int n = corpus.size();
        double k1 = 1.2, b = 0.75;
        List<SectionHit> hits = new ArrayList<>();
        for (Doc c : corpus) {
            Map<String, Long> tf = c.terms().stream().collect(Collectors.groupingBy(t -> t, Collectors.counting()));
            double score = 0;
            for (String term : new HashSet<>(q)) {
                long f = tf.getOrDefault(term, 0L);
                if (f == 0) continue;
                double idf = Math.log(1 + (n - df.get(term) + 0.5) / (df.get(term) + 0.5));
                score += idf * (f * (k1 + 1)) / (f + k1 * (1 - b + b * c.terms().size() / avgLen));
            }
            if (score > 0) {
                hits.add(new SectionHit(c.doc().getId(), c.doc().getTitle(), c.doc().getVersionLabel(), c.doc().getEffectiveFrom(),
                        c.section().getAnchor(), c.section().getHeading(), c.section().getBody(), Math.round(score * 1000) / 1000.0));
            }
        }
        hits.sort(Comparator.comparingDouble(SectionHit::score).reversed());
        return hits.stream().limit(limit).toList();
    }

    static List<String> tokens(String text) {
        List<String> out = new ArrayList<>();
        for (String raw : TOKEN.split(text.toLowerCase(Locale.ROOT))) {
            if (raw.isEmpty() || STOP.contains(raw)) continue;
            String t = SYNONYMS.getOrDefault(raw, raw);
            if (t.length() > 3 && t.endsWith("s")) t = t.substring(0, t.length() - 1);
            out.add(t);
        }
        return out;
    }

    /** Splits markdown into sections at "## " headings. Text before the first heading becomes "Overview". */
    static List<PolicyDocumentSection> parse(UUID documentId, String markdown) {
        if (markdown == null || markdown.isBlank()) return List.of();
        if (markdown.length() > 200_000) throw ApiException.badRequest("DOCUMENT_TOO_LARGE", "Policy documents are limited to 200,000 characters");
        List<PolicyDocumentSection> sections = new ArrayList<>();
        String heading = "Overview";
        StringBuilder body = new StringBuilder();
        Set<String> anchors = new HashSet<>();
        for (String line : markdown.split("\\r?\\n")) {
            if (line.startsWith("## ")) {
                addSection(sections, documentId, heading, body, anchors);
                heading = line.substring(3).trim();
                body.setLength(0);
            } else if (!line.startsWith("# ")) {
                body.append(line).append('\n');
            }
        }
        addSection(sections, documentId, heading, body, anchors);
        return sections;
    }

    private static void addSection(List<PolicyDocumentSection> out, UUID docId, String heading, StringBuilder body, Set<String> anchors) {
        String text = body.toString().strip();
        if (text.isEmpty()) return;
        String anchor = heading.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-").replaceAll("(^-|-$)", "");
        if (anchor.isEmpty()) anchor = "section";
        String unique = anchor;
        int i = 2;
        while (!anchors.add(unique)) unique = anchor + "-" + i++;
        out.add(new PolicyDocumentSection(docId, out.size() + 1, unique, heading, text));
    }
}
