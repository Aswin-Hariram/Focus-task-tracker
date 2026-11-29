package com.productivity.app.service;

import com.productivity.task.entity.Task;
import com.productivity.task.enums.Priority;
import jakarta.persistence.EntityManager;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class TaskSearch {
    private enum Field { NAME, DESCRIPTION, CATEGORY, NOTES, ATTACHMENT, LINK, TASKS }

    private static final List<Field> RESULT_GROUPS = List.of(Field.TASKS, Field.NOTES, Field.ATTACHMENT, Field.LINK);

    private record Source(Field field, String label, String entity, String taskId, String text) {
        String matches() {
            return "lower(" + text + ") like :pattern escape '!'";
        }

        String predicate() {
            if ("Task".equals(entity)) {
                return matches().replace("s.", "t.");
            }
            return "exists (select 1 from " + entity + " s where " + taskId + " = t.id and " + matches() + ")";
        }

        String evidenceQuery() {
            return "select " + taskId + ", min(" + text + ") from " + entity + " s where "
                    + taskId + " in :ids and " + matches() + " group by " + taskId;
        }
    }

    private static final List<Source> SOURCES = List.of(
            new Source(Field.NAME, "Task name", "Task", "s.id", "s.name"),
            new Source(Field.DESCRIPTION, "Description", "Task", "s.id", "s.description"),
            new Source(Field.CATEGORY, "Category", "Task", "s.id", "s.category.name"),
            new Source(Field.NOTES, "Completion note", "Task", "s.id", "s.completionNote"),
            new Source(Field.NOTES, "Timer note", "Task", "s.id", "s.timerSessionNote"),
            new Source(Field.NOTES, "Progress update", "ProgressUpdate", "s.task.id", "s.description"),
            new Source(Field.NOTES, "Reminder", "ProgressUpdate", "s.task.id", "s.reminder"),
            new Source(Field.NOTES, "Completion note", "TaskIteration", "s.task.id", "s.completionNote"),
            new Source(Field.NOTES, "Timer note", "TaskTimeLog", "s.task.id", "s.note"),
            new Source(Field.NOTES, "Activity note", "TaskActivity", "s.taskId", "s.note"),
            new Source(Field.ATTACHMENT, "Attachment", "Attachment", "s.taskId", "s.originalName"),
            new Source(Field.LINK, "Link title", "ReferenceLink", "s.taskId", "s.label"),
            new Source(Field.LINK, "Link URL", "ReferenceLink", "s.taskId", "s.url")
    );

    private record SearchTerm(String text, Field field) {
        static SearchTerm parse(String input, String selectedField) {
            String term = input == null ? "" : input.strip();
            int separator = term.indexOf(':');
            boolean usePrefix = selectedField == null || selectedField.isBlank();
            String scope = usePrefix ? (separator < 0 ? "" : term.substring(0, separator)) : selectedField;
            Field field = Arrays.stream(Field.values())
                    .filter(candidate -> candidate.name().equalsIgnoreCase(scope))
                    .findFirst().orElse(null);
            return new SearchTerm(field != null && usePrefix ? term.substring(separator + 1).strip() : term, field);
        }

        String escaped() {
            return text.toLowerCase(Locale.ROOT).replace("!", "!!").replace("%", "!%").replace("_", "!_");
        }

        String pattern() {
            return "%" + escaped() + "%";
        }

        List<Source> sources() {
            return field == null ? SOURCES : SOURCES.stream().filter(source ->
                    field == Field.TASKS ? "Task".equals(source.entity()) && source.field() != Field.NOTES
                            : source.field() == field).toList();
        }

        String predicate() {
            return sources().stream().map(Source::predicate).collect(Collectors.joining(" or "));
        }
    }

    public record Excerpt(String before, String match, String after) {}
    public record Evidence(String field, boolean title, Excerpt text) {}
    public record Match(Task task, Evidence evidence) {}
    public record Preview(List<Match> matches, Map<String, Long> counts) {}

    private final EntityManager entityManager;

    public TaskSearch(EntityManager entityManager) {
        this.entityManager = entityManager;
    }

    @Transactional(readOnly = true)
    public List<Task> find(String input, String selectedField, Long category, Priority priority, boolean relevance, int limit) {
        return find(SearchTerm.parse(input, selectedField), category, priority, relevance, limit);
    }

    @Transactional(readOnly = true)
    public List<Match> preview(String input, String selectedField) {
        return preview(SearchTerm.parse(input, selectedField));
    }

    @Transactional(readOnly = true)
    public Preview groupedPreview(String input, String selectedField) {
        SearchTerm term = SearchTerm.parse(input, selectedField == null ? "all" : selectedField);
        if (term.text().isEmpty()) {
            return new Preview(List.of(), Map.of());
        }
        String groupCounts = RESULT_GROUPS.stream()
                .map(group -> "count(case when " + new SearchTerm(term.text(), group).predicate() + " then 1 end)")
                .collect(Collectors.joining(", "));
        var all = new SearchTerm(term.text(), null);
        var counts = entityManager.createQuery("select count(t), " + groupCounts
                        + " from Task t where t.archived = false and (" + all.predicate() + ")", Object[].class)
                .setParameter("pattern", term.pattern())
                .getSingleResult();
        Map<String, Long> totals = new HashMap<>();
        totals.put("all", (Long) counts[0]);
        for (int index = 0; index < RESULT_GROUPS.size(); index++) {
            totals.put(RESULT_GROUPS.get(index).name().toLowerCase(Locale.ROOT), (Long) counts[index + 1]);
        }
        return new Preview(preview(term), totals);
    }

    private List<Match> preview(SearchTerm term) {
        if (term.text().isEmpty()) {
            return List.of();
        }
        var tasks = find(term, null, null, true, 6);
        var pending = tasks.stream().map(Task::getId).collect(Collectors.toCollection(LinkedHashSet::new));
        Map<Long, Evidence> evidence = new HashMap<>();
        Pattern literal = Pattern.compile(term.text(), Pattern.LITERAL | Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
        for (Source source : term.sources()) {
            if (pending.isEmpty()) {
                break;
            }
            var rows = entityManager.createQuery(source.evidenceQuery(), Object[].class)
                    .setParameter("ids", pending)
                    .setParameter("pattern", term.pattern())
                    .getResultList();
            for (Object[] row : rows) {
                Long id = (Long) row[0];
                boolean title = source.field() == Field.NAME;
                evidence.put(id, new Evidence(source.label(), title, excerpt((String) row[1], literal, title)));
                pending.remove(id);
            }
        }
        return tasks.stream().map(task -> new Match(task, evidence.get(task.getId()))).toList();
    }

    private static Excerpt excerpt(String value, Pattern literal, boolean title) {
        var match = literal.matcher(value);
        if (!match.find()) {
            return new Excerpt(value.substring(0, Math.min(value.length(), 160)), "", "");
        }
        int start = title ? 0 : Math.max(0, match.start() - 55);
        int end = title ? value.length() : Math.min(value.length(), match.end() + 75);
        return new Excerpt((start > 0 ? "…" : "") + value.substring(start, match.start()),
                match.group(), value.substring(match.end(), end) + (end < value.length() ? "…" : ""));
    }

    private List<Task> find(SearchTerm term, Long category, Priority priority, boolean relevance, int limit) {
        boolean hasText = !term.text().isEmpty();
        if (!hasText && (term.field() != null || limit > 0)) {
            return List.of();
        }

        StringBuilder jpql = new StringBuilder("select t from Task t where t.archived = false");
        if (category != null) {
            jpql.append(" and t.category.id = :category");
        }
        if (priority != null) {
            jpql.append(" and t.priority = :priority");
        }
        if (hasText) {
            jpql.append(" and (").append(term.predicate()).append(")");
        }
        boolean rankNames = relevance && hasText && (term.field() == null || term.field() == Field.NAME || term.field() == Field.TASKS);
        jpql.append(" order by ");
        if (rankNames) {
            jpql.append("""
                    case when lower(t.name) = :exact then 0
                         when lower(t.name) like :prefix escape '!' then 1
                         when lower(t.name) like :pattern escape '!' then 2
                         else 3 end,
                    """);
        }
        jpql.append(" t.createdAt desc, t.id desc");

        var query = entityManager.createQuery(jpql.toString(), Task.class);
        if (category != null) {
            query.setParameter("category", category);
        }
        if (priority != null) {
            query.setParameter("priority", priority);
        }
        if (hasText) {
            query.setParameter("pattern", term.pattern());
            if (rankNames) {
                query.setParameter("exact", term.text().toLowerCase(Locale.ROOT));
                query.setParameter("prefix", term.escaped() + "%");
            }
        }
        if (limit > 0) {
            query.setMaxResults(limit);
        }
        return query.getResultList();
    }
}
