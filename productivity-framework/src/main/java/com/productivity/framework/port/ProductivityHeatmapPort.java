package com.productivity.framework.port;

import java.time.LocalDate;
import java.util.List;

public interface ProductivityHeatmapPort {
    List<List<HeatCell>> productivityHeatmap(LocalDate start, LocalDate end);

    record HeatCell(int intensity, String label) {}
}
