package com.productivity.category.service;

import com.productivity.category.entity.Category;
import com.productivity.category.repository.CategoryRepository;
import com.productivity.core.exception.ResourceNotFoundException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(readOnly = true)
public class CategoryService {
    private final CategoryRepository repository;

    public CategoryService(CategoryRepository repository) { this.repository = repository; }

    public List<Category> findAll() { return repository.findAllByOrderByArchivedAscNameAsc(); }
    public List<Category> findActive() { return repository.findByArchivedFalseOrderByNameAsc(); }
    public Category get(Long id) {
        return repository.findById(id).orElseThrow(() -> new ResourceNotFoundException("Category not found"));
    }

    @Transactional
    public Category save(Category category) {
        repository.findByNameIgnoreCase(category.getName())
                .filter(existing -> !java.util.Objects.equals(existing.getId(), category.getId()))
                .ifPresent(existing -> { throw new IllegalArgumentException("A category with this name already exists"); });
        return repository.save(category);
    }

    @Transactional
    public Category update(Long id, String name, String color) {
        return update(id, name, color, null);
    }

    @Transactional
    public Category update(Long id, String name, String color, String icon) {
        Category category = get(id);
        String trimmedName = name == null ? "" : name.trim();
        if (trimmedName.isEmpty() || trimmedName.length() > 60) {
            throw new IllegalArgumentException("Enter a category name (up to 60 characters)");
        }
        repository.findByNameIgnoreCase(trimmedName)
                .filter(existing -> !java.util.Objects.equals(existing.getId(), id))
                .ifPresent(existing -> { throw new IllegalArgumentException("A category with this name already exists"); });
        category.setName(trimmedName);
        if (color != null && !color.isBlank()) {
            String trimmedColor = color.trim();
            if (!trimmedColor.matches("^#[0-9A-Fa-f]{6}$")) {
                throw new IllegalArgumentException("Choose a valid hex color");
            }
            category.setColor(trimmedColor);
        }
        if (icon != null) {
            String trimmedIcon = icon.isBlank() ? null : icon.trim();
            if (trimmedIcon != null && !com.productivity.category.entity.CategoryIcon.isKnown(trimmedIcon)) {
                throw new IllegalArgumentException("Choose an icon from the category icon pack");
            }
            category.setIcon(trimmedIcon);
        }
        return repository.save(category);
    }

    public Map<Long, Long> taskCounts() {
        var counts = new HashMap<Long, Long>();
        for (Object[] row : repository.countTasksByCategory()) {
            counts.put(((Number) row[0]).longValue(), ((Number) row[1]).longValue());
        }
        return counts;
    }

    @Transactional
    public boolean deleteUnused(Long id) { return repository.deleteUnused(id) > 0; }

    @Transactional
    public void toggleArchived(Long id) {
        Category category = get(id);
        category.setArchived(!category.isArchived());
    }
}
