package ru.quard0r.kcrbackend.imports.dto;

import lombok.Builder;
import ru.quard0r.kcrbackend.imports.model.ImportRow;

@Builder
public record ImportRowResponse(
        int rowNo, String action, String kcrCode, Long targetClientId,
        String sheet, Integer excelRow, String excelColumn, String message,
        String organizationName, Integer totalInFile, Integer totalResolved, Integer notTransferred
) {
    public static ImportRowResponse from(ImportRow row)
    {
        return ImportRowResponse.builder()
                .rowNo(row.getRowNo())
                .action(row.getAction().name())
                .kcrCode(row.getKcrCode())
                .targetClientId(row.getTargetClientId())
                .sheet(row.getSheet())
                .excelRow(row.getExcelRow())
                .excelColumn(row.getExcelColumn())
                .message(row.getMessage())
                .build();
    }

    public static ImportRowResponse from(ImportRow row, ClientUpsertCommand command)
    {
        return ImportRowResponse.builder()
                .rowNo(row.getRowNo())
                .action(row.getAction().name())
                .kcrCode(row.getKcrCode())
                .targetClientId(row.getTargetClientId())
                .sheet(row.getSheet())
                .excelRow(row.getExcelRow())
                .excelColumn(row.getExcelColumn())
                .message(row.getMessage())
                .organizationName(command.organizationName())
                .build();
    }

    public static ImportRowResponse from(ImportRow row, SnapshotCreateCommand command)
    {
        return ImportRowResponse.builder()
                .rowNo(row.getRowNo())
                .action(row.getAction().name())
                .kcrCode(row.getKcrCode())
                .targetClientId(row.getTargetClientId())
                .sheet(row.getSheet())
                .excelRow(row.getExcelRow())
                .excelColumn(row.getExcelColumn())
                .message(row.getMessage())
                .totalInFile(command.totalDocuments())
                .totalResolved(row.getResolvedTotal())
                .notTransferred(command.notTransferredDocuments())
                .build();
    }
}
