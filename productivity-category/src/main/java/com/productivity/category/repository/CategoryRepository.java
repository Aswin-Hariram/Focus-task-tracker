package com.productivity.category.repository;

import com.productivity.category.entity.Category;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

public interface CategoryRepository extends JpaRepository<Category, Long> {
    List<Category> findAllByOrderByArchivedAscNameAsc();
    List<Category> findByArchivedFalseOrderByNameAsc();
    Optional<Category> findByNameIgnoreCase(String name);

    @Query(value = "select category_id, count(*) from tasks group by category_id", nativeQuery = true)
    List<Object[]> countTasksByCategory();

    @Modifying
    @Query(value = """
            delete from categories where id = :id
              and not exists (select 1 from tasks where category_id = :id)
            """, nativeQuery = true)
    int deleteUnused(Long id);
}
