package com.productivity.remember.controller;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.productivity.framework.port.TaskContextPort;
import jakarta.servlet.http.HttpServletRequest;
import java.net.URI;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Controller;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.server.ResponseStatusException;

@Controller
public class RememberController {
    public static final int SEARCH_PAGE_SIZE = 8;
    private static final Set<String> TYPES = Set.of("text", "date", "link", "file", "code", "checklist",
            "procedure", "step", "contact", "fields", "password", "warning", "table", "location", "number", "section", "divider");
    private static final Set<String> CONTAINERS = Set.of("section", "procedure", "step");
    private final JdbcTemplate database;

    private final ObjectMapper json;
    private final TaskContextPort tasks;

    public RememberController(JdbcTemplate database, ObjectMapper json, TaskContextPort tasks) {
        this.database = database;
        this.json = json;
        this.tasks = tasks;
    }

    @GetMapping("/remember")
    public String page(Model model) {
        model.addAttribute("pageTitle", "Remember");
        return "remember";
    }

    @GetMapping("/remember/search-preview")
    @Transactional(readOnly = true)
    public ResponseEntity<SearchPreview> searchPreview(@RequestParam(defaultValue = "") String query,
                                                       @RequestParam(defaultValue = "0") int page,
                                                       HttpServletRequest request) {
        if (page < 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid search page");
        }
        String trimmed = query == null ? "" : query.strip();
        if (trimmed.isEmpty()) {
            return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                    .body(new SearchPreview(List.of(), 0, false));
        }
        List<String> terms = Arrays.stream(trimmed.toLowerCase(java.util.Locale.ROOT).split("\\s+"))
                .filter(t -> !t.isEmpty())
                .distinct()
                .limit(12)
                .toList();
        var where = new StringBuilder("i.state <> 'trash'");
        var filterParams = new ArrayList<Object>();
        for (String term : terms) {
            where.append("""
                     and (position(? in lower(i.title)) > 0
                          or position(? in lower(i.description)) > 0
                          or position(? in lower(coalesce(i.collection, ''))) > 0
                          or position(? in lower(i.tags)) > 0
                          or exists (
                              select 1 from remember_blocks b
                              where b.item_id = i.id
                                and (position(? in lower(b.title)) > 0 or position(? in lower(b.body)) > 0)
                          )
                          or exists (
                              select 1 from remember_attachments a
                              where a.item_id = i.id
                                and position(? in lower(a.file_name)) > 0
                          ))
                    """);
            for (int i = 0; i < 7; i++) filterParams.add(term);
        }
        Long total = database.queryForObject("select count(*) from remember_items i where " + where,
                Long.class, filterParams.toArray());
        long count = total == null ? 0 : total;
        if (count == 0) {
            return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                    .body(new SearchPreview(List.of(), 0, false));
        }
        var selectParams = new ArrayList<Object>(filterParams);
        String firstTerm = terms.get(0);
        selectParams.add(firstTerm);
        selectParams.add(SEARCH_PAGE_SIZE);
        selectParams.add((long) page * SEARCH_PAGE_SIZE);
        String contextPath = request.getContextPath();
        var matches = database.query("""
                select i.id, i.title, i.collection, i.tags, i.state, i.pinned
                from remember_items i
                where """ + " " + where + """
                order by case when position(? in lower(i.title)) > 0 then 0 else 1 end,
                         i.pinned desc, i.updated_at desc, i.id
                limit ? offset ?
                """, (row, index) -> {
            UUID id = row.getObject("id", UUID.class);
            String title = row.getString("title");
            String collection = row.getString("collection");
            String tags = row.getString("tags");
            String state = row.getString("state");
            boolean pinned = row.getBoolean("pinned");
            List<String> parts = new ArrayList<>();
            if ("archived".equals(state)) parts.add("Archived");
            if (pinned) parts.add("Pinned");
            if (collection != null && !collection.isBlank()) parts.add(collection);
            if (tags != null && !tags.isBlank()) parts.add(tags);
            String detail = parts.isEmpty() ? "Remember item" : String.join(" · ", parts);
            String blockSuffix = findMatchingBlockFragment(id, firstTerm);
            return new SearchResult(title, detail, contextPath + "/remember#item=" + id + blockSuffix);
        }, selectParams.toArray());
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(new SearchPreview(matches, count, ((long) page + 1) * SEARCH_PAGE_SIZE < count));
    }

    private String findMatchingBlockFragment(UUID itemId, String term) {
        List<UUID> ids = database.query("""
                select id from remember_blocks
                where item_id = ?
                  and (position(? in lower(title)) > 0 or position(? in lower(body)) > 0)
                order by sort_order, id
                limit 1
                """, (row, index) -> row.getObject("id", UUID.class), itemId, term, term);
        return ids.isEmpty() ? "" : "&block=" + ids.get(0);
    }

    @GetMapping("/remember/items")
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public ResponseEntity<Library> items(@RequestParam(defaultValue = "false") boolean summary,
                                         @RequestParam(required = false) UUID itemId,
                                         @RequestParam(name = "term", required = false) List<String> terms) {
        List<String> search = terms == null ? List.of() : terms;
        require(search.size() <= 24 && search.stream().allMatch(term -> valid(term, 120)),
                "Search contains too many terms.");
        var collections = database.queryForList("select name from remember_collections order by name", String.class);
        Map<UUID, List<Block>> blocks = new HashMap<>();
        var parameters = new ArrayList<Object>();
        String body = "body";
        if (summary) {
            var predicate = new StringBuilder("type in ('date', 'checklist')");
            for (String term : search.stream().map(s -> s.toLowerCase(java.util.Locale.ROOT)).distinct().toList()) {
                predicate.append(" or position(? in lower(body)) > 0");
                parameters.add(term);
            }
            body = "case when " + predicate + " then body when type = 'code' then left(body, 320) else '' end as body";
        }
        String itemFilter = itemId == null ? "" : " where item_id = ?";
        if (itemId != null) parameters.add(itemId);
        database.query("select item_id, id, parent_block_id, type, title, optional_step, required_step_id, remind_at, " + body
                + " from remember_blocks" + itemFilter + " order by sort_order, id", row -> {
            blocks.computeIfAbsent(row.getObject("item_id", UUID.class), key -> new ArrayList<>())
                    .add(readBlock(row));
        }, parameters.toArray());
        Map<String, ActiveRun> activeRunByProc = new java.util.LinkedHashMap<>();
        String runFilter = itemId == null ? "where finished_at is null" : "where finished_at is null and item_id = ?";
        database.query("select id, item_id, procedure_id, snapshot, completed_steps, started_at from procedure_runs "
                + runFilter + " order by started_at desc, id", row -> {
            UUID runItemId = row.getObject("item_id", UUID.class);
            UUID procId = row.getObject("procedure_id", UUID.class);
            String key = runItemId + ":" + procId;
            if (activeRunByProc.containsKey(key)) return;
            RunSnapshot snap = snapshot(row.getString("snapshot"));
            List<Block> steps = snap == null || snap.blocks() == null ? List.of()
                    : snap.blocks().stream().filter(b -> "step".equals(b.type())).toList();
            int completed = Math.min(Math.max(0, row.getInt("completed_steps")), steps.size());
            String currentStepTitle = completed < steps.size() ? steps.get(completed).title() : "";
            activeRunByProc.put(key, new ActiveRun(
                    row.getObject("id", UUID.class),
                    runItemId,
                    procId,
                    completed,
                    steps.size(),
                    currentStepTitle == null ? "" : currentStepTitle,
                    iso(row.getTimestamp("started_at"))));
        }, itemId == null ? new Object[0] : new Object[] {itemId});
        List<ActiveRun> activeRuns = List.copyOf(activeRunByProc.values());
        Map<UUID, List<Long>> linkedTasks = new HashMap<>();
        String taskFilter = itemId == null ? "" : " where item_id = ?";
        database.query("select item_id, task_id from remember_item_tasks" + taskFilter + " order by sort_order, task_id",
                row -> {
                    linkedTasks.computeIfAbsent(row.getObject("item_id", UUID.class), key -> new ArrayList<>())
                            .add(row.getLong("task_id"));
                }, itemId == null ? new Object[0] : new Object[] {itemId});
        String filter = itemId == null ? "" : " where id = ?";
        var items = database.query("""
                select id, title, description, collection, tags, state, pinned, source_task_id,
                       revision, created_at, updated_at from remember_items
                """ + filter + " order by updated_at desc, id", (row, index) -> {
            UUID id = row.getObject("id", UUID.class);
            Long sourceTaskId = row.getObject("source_task_id", Long.class);
            List<Long> taskIds = linkedTasks.getOrDefault(id, List.of());
            if (taskIds.isEmpty() && sourceTaskId != null) {
                taskIds = List.of(sourceTaskId);
            }
            return new Item(id, row.getString("title"), row.getString("description"),
                    row.getString("collection"), row.getString("tags"), row.getString("state"),
                    row.getBoolean("pinned"), sourceTaskId, taskIds,
                    row.getLong("revision"), iso(row.getTimestamp("created_at")), iso(row.getTimestamp("updated_at")),
                    blocks.getOrDefault(id, List.of()));
        }, itemId == null ? new Object[0] : new Object[] {itemId});
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(new Library(collections, items, activeRuns));
    }

    @PostMapping("/remember/collections")
    @Transactional
    public ResponseEntity<Void> createCollection(@RequestBody CollectionInput input) {
        require(input != null && valid(input.name(), 80) && !input.name().isBlank(), "Enter a collection name.");
        String name = input.name().strip();
        int created = database.update("insert into remember_collections(name) values (?) on conflict do nothing", name);
        if (created == 0) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Collection already exists.");
        }
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/remember/collections/rename")
    @Transactional
    public ResponseEntity<Void> renameCollection(@RequestBody CollectionRename input) {
        require(input != null && valid(input.oldName(), 80) && !input.oldName().isBlank()
                && valid(input.newName(), 80) && !input.newName().isBlank(), "Enter a collection name.");
        String oldName = input.oldName().strip();
        String newName = input.newName().strip();
        if (oldName.equals(newName)) {
            return ResponseEntity.noContent().build();
        }
        Long exists = database.queryForObject("select count(*) from remember_collections where name = ?",
                Long.class, oldName);
        if (exists == null || exists == 0) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Collection was not found.");
        }
        int created = database.update("insert into remember_collections(name) values (?) on conflict do nothing",
                newName);
        if (created == 0) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Collection already exists.");
        }
        database.update("update remember_items set collection = ?, revision = revision + 1, updated_at = current_timestamp where collection = ?", newName, oldName);
        database.update("delete from remember_collections where name = ?", oldName);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/remember/collections/delete")
    @Transactional
    public ResponseEntity<Void> deleteCollection(@RequestBody CollectionInput input) {
        require(input != null && valid(input.name(), 80) && !input.name().isBlank(), "Choose a collection.");
        String name = input.name().strip();
        database.update("update remember_items set collection = null, revision = revision + 1, updated_at = current_timestamp where collection = ?", name);
        int deleted = database.update("delete from remember_collections where name = ?", name);
        if (deleted == 0) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Collection was not found.");
        }
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/remember/items")
    @Transactional
    public ResponseEntity<Saved> save(@RequestBody Item input) {
        require(input != null, "Invalid item details.");
        String normalizedCollection = input.collection() == null || input.collection().isBlank()
                ? null : input.collection().strip();
        String normalizedTags = input.tags() == null ? "" : Arrays.stream(input.tags().split(","))
                .map(String::strip).filter(t -> !t.isEmpty()).distinct()
                .collect(java.util.stream.Collectors.joining(", "));
        List<Long> normalizedTaskIds = normalizeLinkedTaskIds(input.linkedTaskIds(), input.sourceTaskId());
        Long primaryTaskId = normalizedTaskIds.isEmpty() ? null : normalizedTaskIds.get(0);
        Item item = new Item(input.id(), input.title() == null ? null : input.title().strip(),
                input.description() == null ? "" : input.description(),
                normalizedCollection,
                normalizedTags,
                input.state(), input.pinned(), primaryTaskId, normalizedTaskIds, input.revision(),
                input.createdAt(), input.updatedAt(), input.blocks());
        validate(item);
        if (item.collection() != null) {
            Long count = database.queryForObject("select count(*) from remember_collections where name = ?",
                    Long.class, item.collection());
            if (count == null || count == 0) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "The selected collection no longer exists.");
            }
        }
        if (!normalizedTaskIds.isEmpty()) {
            Set<Long> existingTaskIds = new LinkedHashSet<>();
            database.query("select task_id from remember_item_tasks where item_id = ?",
                    row -> { existingTaskIds.add(row.getLong("task_id")); }, item.id());
            Long legacySource = database.query("select source_task_id from remember_items where id = ?",
                    row -> row.next() ? row.getObject("source_task_id", Long.class) : null, item.id());
            if (legacySource != null) {
                existingTaskIds.add(legacySource);
            }
            for (Long taskId : normalizedTaskIds) {
                if (tasks.currentIteration(taskId).isEmpty()) {
                    require(existingTaskIds.contains(taskId), "Choose an existing task ID.");
                }
            }
        }
        int written;
        if (item.revision() == -1) {
            written = database.update("""
                    insert into remember_items(id, title, description, collection, tags, state, pinned, source_task_id)
                    values (?, ?, ?, ?, ?, ?, ?, ?) on conflict do nothing
                    """, item.id(), item.title(), item.description(), item.collection(), item.tags(),
                    item.state(), item.pinned(), item.sourceTaskId());
        } else {
            written = database.update("""
                    update remember_items set title = ?, description = ?, collection = ?, tags = ?, state = ?,
                       pinned = ?, source_task_id = ?, revision = revision + 1, updated_at = current_timestamp
                    where id = ? and revision = ?
                    """, item.title(), item.description(), item.collection(), item.tags(), item.state(),
                    item.pinned(), item.sourceTaskId(), item.id(), item.revision());
        }
        if (written == 0) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "This item changed in another window.");
        }
        database.update("delete from remember_item_tasks where item_id = ?", item.id());
        if (!normalizedTaskIds.isEmpty()) {
            List<Object[]> taskRows = new ArrayList<>();
            for (int i = 0; i < normalizedTaskIds.size(); i++) {
                taskRows.add(new Object[] { item.id(), normalizedTaskIds.get(i), i });
            }
            database.batchUpdate("""
                    insert into remember_item_tasks(item_id, task_id, sort_order) values (?, ?, ?)
                    """, taskRows);
        }
        Map<UUID, Block> existing = new HashMap<>();
        Map<UUID, Integer> positions = new HashMap<>();
        database.query("""
                select id, parent_block_id, type, title, body, sort_order, optional_step, required_step_id, remind_at from remember_blocks where item_id = ?
                """, row -> {
            UUID id = row.getObject("id", UUID.class);
            existing.put(id, readBlock(row));
            positions.put(id, row.getInt("sort_order"));
        }, item.id());
        List<Object[]> inserts = new ArrayList<>();
        List<Object[]> updates = new ArrayList<>();
        int position = 0;
        for (Block block : item.blocks()) {
            Block previous = existing.remove(block.id());
            if (previous == null) {
                inserts.add(new Object[] { block.id(), item.id(), block.parentId(), block.type(), block.title(),
                        block.body(), position, block.optionalStep(), block.requiredStepId(), reminderTime(block) });
            } else if (!block.equals(previous) || positions.get(block.id()) != position) {
                updates.add(new Object[] { block.parentId(), block.type(), block.title(), block.body(), position,
                        block.optionalStep(), block.requiredStepId(), reminderTime(block), item.id(), block.id() });
            }
            position++;
        }
        if (!inserts.isEmpty()) {
            database.batchUpdate("""
                    insert into remember_blocks(id, item_id, parent_block_id, type, title, body, sort_order,
                                                optional_step, required_step_id, remind_at)
                    values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                    """, inserts);
        }
        if (!updates.isEmpty()) {
            database.batchUpdate("""
                    update remember_blocks set parent_block_id = ?, type = ?, title = ?, body = ?, sort_order = ?,
                       optional_step = ?, required_step_id = ?, remind_at = ?
                    where item_id = ? and id = ?
                    """, updates);
        }
        if (!existing.isEmpty()) {
            List<Object[]> deletes = existing.keySet().stream()
                    .map(removed -> new Object[] { item.id(), removed }).toList();
            database.batchUpdate("delete from remember_blocks where item_id = ? and id = ?", deletes);
        }
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(new Saved(item.revision() + 1, null, Set.of()));
    }

    @PostMapping("/remember/items/delete")
    @Transactional
    public ResponseEntity<Void> deleteItem(@RequestBody ItemDelete input) {
        require(input != null && input.id() != null && input.revision() >= 0, "Invalid item.");
        int deleted = database.update("""
                delete from remember_items where id = ? and state = 'trash' and revision = ?
                """, input.id(), input.revision());
        if (deleted == 0) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Move the item to Trash before deleting it permanently, or refresh if it changed.");
        }
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/remember/trash/empty")
    @Transactional
    public ResponseEntity<Map<String, Integer>> emptyTrash(@RequestBody TrashSelection input) {
        List<ItemDelete> confirmed = input == null ? null : input.items();
        require(confirmed != null && !confirmed.isEmpty(), "Review the items in Trash first.");
        for (ItemDelete item : confirmed) {
            require(item != null && item.id() != null && item.revision() >= 0, "Invalid trash selection.");
            int deleted = database.update("""
                    delete from remember_items where id = ? and state = 'trash' and revision = ?
                    """, item.id(), item.revision());
            if (deleted == 0) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "Trash changed. Refresh to review it again.");
            }
        }
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(Map.of("deleted", confirmed.size()));
    }

    @GetMapping("/remember/runs")
    public ResponseEntity<List<Run>> runs(@RequestParam UUID itemId, @RequestParam UUID procedureId) {
        var history = database.query("""
                select id, snapshot, completed_steps, notes, revision, started_at, finished_at, skipped_steps
                from procedure_runs where item_id = ? and procedure_id = ? order by started_at desc, id limit 100
                """, (row, index) -> new Run(row.getObject("id", UUID.class),
                        snapshot(row.getString("snapshot")), row.getInt("completed_steps"), row.getString("notes"),
                        row.getLong("revision"), iso(row.getTimestamp("started_at")), iso(row.getTimestamp("finished_at")),
                        skippedSteps(row.getString("skipped_steps"))),
                itemId, procedureId);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(history);
    }

    @PostMapping("/remember/runs/start")
    @Transactional(isolation = Isolation.REPEATABLE_READ)
    public ResponseEntity<SavedRun> startRun(@RequestBody RunStart input) throws JsonProcessingException {
        require(input != null && input.itemId() != null && input.procedureId() != null, "Choose a procedure.");
        var blocks = database.query("""
                select b.id, b.parent_block_id, b.type, b.title, b.body, b.optional_step, b.required_step_id, b.remind_at
                from remember_blocks b join remember_items i on i.id = b.item_id
                where i.id = ? and i.state = 'active' order by b.sort_order
                """, (row, index) -> readBlock(row), input.itemId());
        var procedure = blocks.stream().filter(block -> block.id().equals(input.procedureId())
                && block.type().equals("procedure")).findFirst();
        require(procedure.isPresent(), "Choose an active procedure.");
        Set<UUID> included = new java.util.HashSet<>();
        included.add(input.procedureId());
        boolean added;
        do {
            added = false;
            for (Block block : blocks) {
                if (included.contains(block.parentId()) && included.add(block.id())) {
                    added = true;
                }
            }
        } while (added);
        List<Block> descendants = blocks.stream()
                .filter(block -> !block.id().equals(input.procedureId()) && included.contains(block.id()))
                .toList();
        require(descendants.stream().anyMatch(block -> block.type().equals("step")), "Add a step before running.");
        var saved = new RunSnapshot(procedure.orElseThrow(), descendants);
        UUID id = UUID.randomUUID();
        database.update("insert into procedure_runs(id, item_id, procedure_id, snapshot) values (?, ?, ?, ?)",
                id, input.itemId(), input.procedureId(), json.writeValueAsString(saved));
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(new SavedRun(id));
    }

    @PostMapping("/remember/runs")
    @Transactional
    public ResponseEntity<Saved> saveRun(@RequestBody RunUpdate input) {
        String notes = input != null && input.notes() != null ? input.notes() : "";
        require(input != null && input.id() != null && valid(notes, 3000), "Invalid procedure progress.");
        var candidates = database.query("""
                select snapshot, completed_steps, revision, skipped_steps from procedure_runs where id = ? for update
                """, (row, index) -> new RunState(snapshot(row.getString("snapshot")),
                        row.getInt("completed_steps"), row.getLong("revision"), skippedSteps(row.getString("skipped_steps"))), input.id());
        if (candidates.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Procedure run was not found.");
        }
        RunState current = candidates.get(0);
        if (current.revision() != input.revision()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "This run changed in another window.");
        }
        var steps = current.snapshot().blocks().stream().filter(block -> block.type().equals("step")).toList();
        int total = steps.size();
        int previous = current.completedSteps();
        int next = input.completedSteps();
        require(next >= 0 && next <= total && Math.abs(next - previous) <= 1, "Update one step at a time.");
        Set<UUID> skipped = new LinkedHashSet<>(current.skippedSteps());
        require(!input.skip() || next > previous, "Choose an optional step to skip.");
        if (next > previous) {
            Block step = steps.get(previous);
            require(!input.skip() || step.optionalStep(), "This step is required.");
            if (input.skip()) {
                skipped.add(step.id());
            } else {
                require(!skipped.contains(step.requiredStepId()), "Complete the prerequisite step first.");
            }
        } else if (next < previous) {
            skipped.remove(steps.get(next).id());
        }
        String skippedValue = String.join(",", skipped.stream().map(UUID::toString).toList());
        database.update("""
                update procedure_runs set notes = ?, completed_steps = ?, skipped_steps = ?, revision = revision + 1,
                   finished_at = case when ? = ? then coalesce(finished_at, current_timestamp) else null end
                where id = ?
                """, notes, next, skippedValue, next, total, input.id());
        String finishedAt = iso(database.queryForObject("select finished_at from procedure_runs where id = ?",
                Timestamp.class, input.id()));
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(new Saved(input.revision() + 1, finishedAt, skipped));
    }

    @PostMapping("/remember/runs/delete")
    @Transactional
    public ResponseEntity<Void> deleteRun(@RequestBody RunDelete input) {
        require(input != null && input.id() != null, "Choose a procedure run.");
        int deleted = database.update("delete from procedure_runs where id = ?", input.id());
        if (deleted == 0) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Procedure run was not found.");
        }
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/remember/reminders/due")
    public ResponseEntity<List<DueReminder>> dueReminders() {
        var due = database.query("""
                select b.id, b.item_id, b.remind_at from remember_blocks b
                join remember_items i on i.id = b.item_id
                where b.type = 'date' and i.state = 'active' and b.remind_at <= ?
                    and b.remind_at >= ?
                order by b.remind_at, b.id
                """, (row, index) -> new DueReminder(row.getObject("item_id", UUID.class),
                        row.getObject("id", UUID.class), isoReminder(row.getObject("remind_at", OffsetDateTime.class))),
                OffsetDateTime.now(), OffsetDateTime.now().minusDays(7));
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(due);
    }

    private static String isoReminder(OffsetDateTime value) {
        return value == null ? null : value.toInstant().toString();
    }

    private static OffsetDateTime reminderTime(Block block) {
        return block.remindAt() == null ? null : OffsetDateTime.parse(block.remindAt());
    }

    private static Block readBlock(java.sql.ResultSet row) throws java.sql.SQLException {
        return new Block(row.getObject("id", UUID.class), row.getObject("parent_block_id", UUID.class),
                row.getString("type"), row.getString("title"), row.getString("body"),
                row.getBoolean("optional_step"), row.getObject("required_step_id", UUID.class),
                isoReminder(row.getObject("remind_at", OffsetDateTime.class)));
    }

    private static Set<UUID> skippedSteps(String value) {
        Set<UUID> skipped = new LinkedHashSet<>();
        if (value != null && !value.isBlank()) {
            Arrays.stream(value.split(",")).map(String::strip).filter(s -> !s.isEmpty()).map(UUID::fromString)
                    .forEach(skipped::add);
        }
        return skipped;
    }

    private static String iso(Timestamp value) {
        return value == null ? null : value.toInstant().toString();
    }

    private RunSnapshot snapshot(String value) {
        try {
            return json.readValue(value, RunSnapshot.class);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("Unable to open procedure snapshot.");
        }
    }

    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<Map<String, String>> rejected(ResponseStatusException exception) {
        return ResponseEntity.status(exception.getStatusCode())
                .body(Map.of("message", Objects.requireNonNullElse(exception.getReason(), "Request failed.")));
    }

    private static void validate(Item item) {
        require(item.id() != null && item.revision() >= -1 && valid(item.title(), 160) && !item.title().isBlank()
                && valid(item.description(), 3000) && valid(item.tags(), 500)
                && (item.collection() == null || valid(item.collection(), 80))
                && item.state() != null && Set.of("active", "archived", "trash").contains(item.state())
                && item.blocks() != null && item.blocks().size() <= 500, "Invalid item details.");
        Map<UUID, Block> ancestors = new HashMap<>();
        Map<UUID, Integer> depths = new HashMap<>();
        for (Block block : item.blocks()) {
            require(block != null && block.id() != null && !ancestors.containsKey(block.id())
                    && block.type() != null && TYPES.contains(block.type())
                    && valid(block.title(), 160) && valid(block.body(), 12000), "Invalid block.");
            Block parent = ancestors.get(block.parentId());
            require(block.parentId() == null || (parent != null && CONTAINERS.contains(parent.type())),
                    "Invalid block parent.");
            boolean step = block.type().equals("step");
            require(parent == null ? !step : switch (parent.type()) {
                case "procedure" -> step;
                case "step" -> !block.type().equals("procedure");
                default -> !step;
            }, "Invalid block nesting.");
            require(step || (!block.optionalStep() && block.requiredStepId() == null),
                    "Only steps can have execution options.");
            if (block.requiredStepId() != null) {
                Block required = ancestors.get(block.requiredStepId());
                require(required != null && required.type().equals("step")
                        && java.util.Objects.equals(block.parentId(), required.parentId()),
                        "A prerequisite must be an earlier step in the same list.");
            }
            int depth = parent == null ? 1 : depths.get(parent.id()) + 1;
            require(depth <= 8, "Block nesting is too deep.");
            validateBody(block);
            ancestors.put(block.id(), block);
            depths.put(block.id(), depth);
        }
    }

    private static void validateBody(Block block) {
        if (block.remindAt() != null) {
            require(block.type().equals("date") && !block.body().isBlank() && valid(block.remindAt(), 40),
                    "A reminder needs a date and a valid time.");
            try {
                OffsetDateTime parsed = reminderTime(block);
                require(parsed.getYear() >= 1 && parsed.getYear() <= 9999,
                        "Enter a valid reminder time.");
            } catch (java.time.format.DateTimeParseException exception) {
                require(false, "Enter a valid reminder time.");
            }
        }
        if (block.body().isBlank()) {
            return;
        }
        if (block.type().equals("date")) {
            try {
                LocalDate.parse(block.body());
            } catch (java.time.format.DateTimeParseException exception) {
                require(false, "Enter a valid date.");
            }
        }
        if (block.type().equals("file")) {
            try {
                UUID.fromString(block.body());
            } catch (IllegalArgumentException exception) {
                require(false, "Attach a valid file.");
            }
        }
        if (block.type().equals("password")) {
            try {
                UUID.fromString(block.body());
            } catch (IllegalArgumentException exception) {
                require(false, "Link a valid Secure vault entry.");
            }
        }
        if (block.type().equals("link")) {
            try {
                URI uri = URI.create(block.body());
                require(("https".equalsIgnoreCase(uri.getScheme()) || "http".equalsIgnoreCase(uri.getScheme()))
                        && uri.getHost() != null && uri.getRawUserInfo() == null, "Enter an HTTP or HTTPS link.");
            } catch (IllegalArgumentException exception) {
                require(false, "Enter a valid link.");
            }
        }
    }

    private static boolean valid(String value, int length) {
        return value != null && value.length() <= length && value.indexOf(0) < 0;
    }

    private static void require(boolean condition, String message) {
        if (!condition) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
        }
    }

    private static List<Long> normalizeLinkedTaskIds(List<Long> linkedTaskIds, Long sourceTaskId) {
        if (linkedTaskIds != null) {
            require(linkedTaskIds.size() <= 50, "You can link up to 50 tasks.");
            Set<Long> unique = new LinkedHashSet<>();
            for (Long taskId : linkedTaskIds) {
                require(taskId != null && taskId > 0, "Choose an existing task ID.");
                unique.add(taskId);
            }
            return List.copyOf(unique);
        }
        if (sourceTaskId != null) {
            require(sourceTaskId > 0, "Choose an existing task ID.");
            return List.of(sourceTaskId);
        }
        return List.of();
    }

    public record Block(UUID id, UUID parentId, String type, String title, String body,
                        boolean optionalStep, UUID requiredStepId, String remindAt) {}
    public record Item(UUID id, String title, String description, String collection, String tags,
                       String state, boolean pinned, Long sourceTaskId, List<Long> linkedTaskIds, long revision,
                       String createdAt, String updatedAt, List<Block> blocks) {}
    public record ActiveRun(UUID runId, UUID itemId, UUID procedureId, int completedSteps, int totalSteps,
                            String currentStepTitle, String startedAt) {}
    public record Library(List<String> collections, List<Item> items, List<ActiveRun> activeRuns) {}
    public record CollectionInput(String name) {}
    public record CollectionRename(String oldName, String newName) {}
    public record ItemDelete(UUID id, long revision) {}
    public record TrashSelection(List<ItemDelete> items) {}
    public record DueReminder(UUID itemId, UUID blockId, String remindAt) {}
    public record RunStart(UUID itemId, UUID procedureId) {}
    public record RunUpdate(UUID id, long revision, int completedSteps, String notes, boolean skip) {}
    public record RunDelete(UUID id) {}
    public record SavedRun(UUID id) {}
    public record RunSnapshot(Block procedure, List<Block> blocks) {}
    public record Run(UUID id, RunSnapshot snapshot, int completedSteps, String notes, long revision,
                      String startedAt, String finishedAt, Set<UUID> skippedSteps) {}
    private record RunState(RunSnapshot snapshot, int completedSteps, long revision, Set<UUID> skippedSteps) {}
    public record Saved(long revision, String finishedAt, Set<UUID> skippedSteps) {}
    public record SearchResult(String name, String detail, String url) {}
    public record SearchPreview(List<SearchResult> matches, long count, boolean hasMore) {}
}
