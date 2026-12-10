package ru.quard0r.kcrbackend.analytics.dto;

import java.util.List;
import lombok.Builder;

@Builder
public record SheetSpec(String title, List<String> columns, List<List<Object>> rows) {}
