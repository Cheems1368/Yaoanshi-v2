package com.medicine.service.ocr;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Component
public class PrescriptionOcrParser {

    private static final double MIN_SCORE = 0.90;
    private static final Pattern EXCLUDED = Pattern.compile(
            "患者|姓名|性别|年龄|身份证|手机|电话|地址|编号|病历|就诊|诊断|医生|医师|药师|药房|收费|金额[：:]|签名|签章|日期|说明|备注|合计|\\d{11,}|\\d{4}[-/.年]\\d{1,2}[-/.月]\\d{1,2}");
    private static final Pattern MEDICINE_FORM = Pattern.compile("(?:片|胶囊|颗粒|散|丸|膏|贴|滴剂|滴眼液|混悬液|口服液|注射液|喷雾剂|制剂|溶液|糖浆|凝胶|栓|缓释剂|吸入剂)$");
    private static final Pattern NAME = Pattern.compile("[\\p{L}\\p{N}][\\p{L}\\p{N}()（）·.\\- ]{1,79}");
    private static final Pattern FREQUENCY = Pattern.compile(
            "(?:每日|每天|每晚|每晨)[一二两三四五六七八九十\\d]+次|每\\d+小时[一二两\\d]+次|\\b(?:QD|BID|TID|QID|Q\\d+H)\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern ROUTE = Pattern.compile("静脉滴注|皮下注射|肌内注射|口服|外用|静滴");
    private static final String AMOUNT = "[0-9]+(?:\\.[0-9]+)?\\s*(?:μg|µg|ug|mg|g|ml|l|iu|u|%|单位|片|粒|袋|滴|支|揿|喷|包)";
    private static final Pattern DOSAGE_IN_USAGE = Pattern.compile("每次\\s*(" + AMOUNT + ")(?![a-z\\d/／])", Pattern.CASE_INSENSITIVE);
    private static final Pattern DOSAGE = Pattern.compile(AMOUNT, Pattern.CASE_INSENSITIVE);
    private static final Pattern SPEC = Pattern.compile(AMOUNT
            + "(?:\\s*[/／xX×*]\\s*(?:" + AMOUNT + "|[0-9]+|片|粒|袋|滴|支|瓶|盒|包|揿|喷))*", Pattern.CASE_INSENSITIVE);
    private static final Pattern DURATION = Pattern.compile("[1-9][0-9]{0,2}天");
    private static final Pattern LABEL = Pattern.compile(
            "(药品名称|药名|规格|单次剂量|每次用量|剂量|频次|用法|给药途径|途径|疗程)\\s*[：:]");
    private final ObjectMapper objectMapper;

    public PrescriptionOcrParser(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    public record TextBlock(String text, double score, double[][] box) {
        public boolean valid() {
            return text != null && Double.isFinite(score) && score >= 0 && score <= 1 && box != null
                    && box.length == 4 && Arrays.stream(box).allMatch(p -> p != null && p.length == 2
                    && Double.isFinite(p[0]) && Double.isFinite(p[1]) && p[0] >= 0 && p[1] >= 0)
                    && right() > left() && bottom() > top();
        }
        double left() { return Arrays.stream(box).mapToDouble(p -> p[0]).min().orElse(0); }
        double right() { return Arrays.stream(box).mapToDouble(p -> p[0]).max().orElse(0); }
        double top() { return Arrays.stream(box).mapToDouble(p -> p[1]).min().orElse(0); }
        double bottom() { return Arrays.stream(box).mapToDouble(p -> p[1]).max().orElse(0); }
        double x() { return (left() + right()) / 2; }
        double y() { return (top() + bottom()) / 2; }
        double height() { return bottom() - top(); }
    }

    private record Column(String field, TextBlock header) { }
    private record Value(String text, double score) { }

    private static class Draft {
        final List<OcrService.OcrItem> items = new ArrayList<>();
        final List<String> medicationLines = new ArrayList<>();
        String failureReason;

        void skipped(String reason) {
            if (failureReason == null || "OCR_LAYOUT_AMBIGUOUS".equals(reason)) {
                failureReason = reason;
            }
        }
    }

    public OcrService.OcrResult parse(List<TextBlock> blocks) {
        if (blocks.isEmpty()) {
            return OcrService.OcrResult.failure("OCR_NO_TEXT");
        }
        if (blocks.stream().anyMatch(b -> !b.valid())) {
            return OcrService.OcrResult.failure("OCR_RESPONSE_INVALID");
        }
        Draft draft = new Draft();
        List<Column> columns = List.of();
        boolean tableInterrupted = false;
        for (List<TextBlock> row : rows(blocks)) {
            List<Column> headers = row.stream()
                    .map(block -> new Column(field(block.text()), block)).toList();
            List<Column> knownHeaders = headers.stream().filter(c -> c.field() != null).toList();
            if (!knownHeaders.isEmpty()) {
                long confidentCount = knownHeaders.stream().filter(c -> c.header().score() >= MIN_SCORE).count();
                boolean named = knownHeaders.stream().anyMatch(c -> "drugName".equals(c.field())
                        && c.header().score() >= MIN_SCORE);
                boolean duplicate = knownHeaders.stream().map(Column::field).distinct().count() != knownHeaders.size();
                if (confidentCount >= 2 && named && !duplicate) {
                    columns = headers.stream().sorted(Comparator.comparingDouble(c -> c.header().left())).toList();
                    tableInterrupted = false;
                } else if (!columns.isEmpty() || knownHeaders.size() >= 2) {
                    columns = List.of();
                    tableInterrupted = true;
                    draft.skipped("OCR_LAYOUT_AMBIGUOUS");
                }
                continue;
            }
            if (row.stream().anyMatch(b -> EXCLUDED.matcher(b.text()).find())) {
                tableInterrupted |= !columns.isEmpty();
                if (tableInterrupted && row.stream().map(TextBlock::text)
                        .anyMatch(text -> !EXCLUDED.matcher(text).find() && hasMedicineEvidence(text.trim()))) {
                    draft.skipped("OCR_LAYOUT_AMBIGUOUS");
                }
                columns = List.of();
                continue;
            }
            if (row.stream().anyMatch(b -> LABEL.matcher(b.text().trim()).lookingAt())) {
                parseLabelledRow(row, draft);
            } else if (!columns.isEmpty()) {
                parseTableRow(row, columns, draft);
            } else if (tableInterrupted && row.stream().anyMatch(b -> hasMedicineEvidence(b.text().trim()))) {
                draft.skipped("OCR_LAYOUT_AMBIGUOUS");
            }
        }
        return result(draft);
    }

    private void parseTableRow(List<TextBlock> row, List<Column> columns, Draft draft) {
        Map<String, Value> cells = new LinkedHashMap<>();
        Set<String> duplicateFields = new HashSet<>();
        Set<String> unassignedFields = new HashSet<>();
        boolean medicineEvidence = false;
        for (TextBlock block : row) {
            if (block.text().isBlank()) {
                continue;
            }
            int column = 0;
            while (column + 1 < columns.size() && block.left() >= columns.get(column + 1).header().left()) {
                column++;
            }
            Column current = columns.get(column);
            String text = block.text().trim();
            if (block.left() < columns.get(0).header().left() - current.header().height() * 0.5) {
                continue;
            }
            boolean crosses = column + 1 < columns.size() && block.right() > columns.get(column + 1).header().left();
            medicineEvidence |= hasMedicineEvidence(text);
            if (crosses) {
                if (current.field() != null) {
                    unassignedFields.add(current.field());
                }
                for (int next = column + 1; next < columns.size() && block.right() > columns.get(next).header().left(); next++) {
                    if (columns.get(next).field() != null) {
                        unassignedFields.add(columns.get(next).field());
                    }
                }
            } else if (current.field() != null) {
                Value value = new Value(text, Math.min(block.score(), current.header().score()));
                if (cells.putIfAbsent(current.field(), value) != null) {
                    duplicateFields.add(current.field());
                }
            }
        }
        Value name = cells.get("drugName");
        boolean plausibleName = name != null && plausibleName(name.text());
        // A straddling block can split content between medicine rows or columns.
        if (!unassignedFields.isEmpty() || duplicateFields.contains("drugName")) {
            draft.skipped("OCR_LAYOUT_AMBIGUOUS");
            return;
        }
        if (!medicineEvidence && !plausibleName) {
            return;
        }
        duplicateFields.forEach(cells::remove);
        if (!duplicateFields.isEmpty()) {
            draft.skipped("OCR_LAYOUT_AMBIGUOUS");
        }
        boolean paired = cells.entrySet().stream().anyMatch(e -> !"drugName".equals(e.getKey())
                && looksLikeMedicineValue(e.getValue().text()));
        if (!plausibleName || (!paired && !MEDICINE_FORM.matcher(name.text()).find())) {
            draft.skipped("OCR_LAYOUT_AMBIGUOUS");
            return;
        }
        addItem(cells, duplicateFields, draft);
    }

    private void parseLabelledRow(List<TextBlock> row, Draft draft) {
        Map<String, Value> cells = new LinkedHashMap<>();
        Set<String> duplicates = new HashSet<>();
        for (TextBlock block : row) {
            String text = block.text().trim();
            Matcher matcher = LABEL.matcher(text);
            if (!matcher.lookingAt()) {
                draft.skipped("OCR_LAYOUT_AMBIGUOUS");
                continue;
            }
            String field = field(matcher.group(1));
            int start = matcher.end();
            while (matcher.find()) {
                addLabelledValue(cells, duplicates, field, text.substring(start, matcher.start()), block.score());
                field = field(matcher.group(1));
                start = matcher.end();
            }
            addLabelledValue(cells, duplicates, field, text.substring(start), block.score());
        }
        duplicates.forEach(cells::remove);
        if (!duplicates.isEmpty()) {
            draft.skipped("OCR_LAYOUT_AMBIGUOUS");
        }
        addItem(cells, duplicates, draft);
    }

    private void addLabelledValue(Map<String, Value> cells, Set<String> duplicates,
                                  String field, String value, double score) {
        String text = value.replaceAll("^[\\s；;,，]+|[\\s；;,，]+$", "");
        if (cells.putIfAbsent(field, new Value(text, score)) != null) {
            duplicates.add(field);
        }
    }

    private void addItem(Map<String, Value> cells, Set<String> duplicateFields, Draft draft) {
        Value name = cells.get("drugName");
        if (name == null || !plausibleName(name.text())) {
            draft.skipped("OCR_LAYOUT_AMBIGUOUS");
            return;
        }
        if (name.score() < MIN_SCORE) {
            if (MEDICINE_FORM.matcher(name.text()).find()) {
                draft.medicationLines.add(name.text());
            }
            draft.skipped("OCR_MEDICATION_LOW_CONFIDENCE");
            return;
        }

        Map<String, Value> accepted = new LinkedHashMap<>();
        Set<String> conflicts = new HashSet<>(duplicateFields);
        for (Map.Entry<String, Value> entry : cells.entrySet()) {
            String field = entry.getKey();
            Value value = entry.getValue();
            if ("drugName".equals(field) || value.text().isBlank()) {
                continue;
            }
            if (value.score() < MIN_SCORE) {
                draft.skipped("OCR_MEDICATION_LOW_CONFIDENCE");
                continue;
            }
            if ("usage".equals(field)) {
                addUsageFields(value, accepted, conflicts, draft);
            } else if (matchesField(field, value.text())) {
                acceptField(accepted, conflicts, field, value);
            } else {
                draft.skipped("OCR_LAYOUT_AMBIGUOUS");
            }
        }
        conflicts.forEach(accepted::remove);
        if (!conflicts.isEmpty()) {
            draft.skipped("OCR_LAYOUT_AMBIGUOUS");
        }

        OcrService.OcrItem item = new OcrService.OcrItem();
        item.setDrugName(name.text());
        double confidence = name.score();
        List<String> line = new ArrayList<>();
        line.add(name.text());
        for (Map.Entry<String, Value> entry : accepted.entrySet()) {
            String text = entry.getValue().text();
            switch (entry.getKey()) {
                case "drugSpec" -> item.setDrugSpec(text);
                case "dosage" -> item.setDosage(text);
                case "frequency" -> item.setFrequency(text);
                case "route" -> item.setRoute(text);
                case "durationDays" -> item.setDurationDays(Integer.parseInt(text.substring(0, text.length() - 1)));
                default -> throw new IllegalStateException("Unsupported OCR medication field");
            }
            line.add(text);
            confidence = Math.min(confidence, entry.getValue().score());
        }
        item.setConfidence(BigDecimal.valueOf(confidence));
        draft.items.add(item);
        draft.medicationLines.add(String.join(" ", line));
    }

    private void addUsageFields(Value usage, Map<String, Value> fields, Set<String> conflicts, Draft draft) {
        String remaining = DOSAGE_IN_USAGE.matcher(usage.text()).replaceAll("");
        remaining = FREQUENCY.matcher(remaining).replaceAll("");
        remaining = ROUTE.matcher(remaining).replaceAll("");
        if (!remaining.matches("[\\s,，;；。/、]*")) {
            draft.skipped("OCR_LAYOUT_AMBIGUOUS");
            return;
        }
        collectMatches(DOSAGE_IN_USAGE.matcher(usage.text()), 1, "dosage", usage.score(), fields, conflicts);
        collectMatches(FREQUENCY.matcher(usage.text()), 0, "frequency", usage.score(), fields, conflicts);
        collectMatches(ROUTE.matcher(usage.text()), 0, "route", usage.score(), fields, conflicts);
    }

    private void collectMatches(Matcher matcher, int group, String field, double score,
                                Map<String, Value> fields, Set<String> conflicts) {
        while (matcher.find()) {
            acceptField(fields, conflicts, field, new Value(matcher.group(group), score));
        }
    }

    private void acceptField(Map<String, Value> fields, Set<String> conflicts, String field, Value value) {
        Value previous = fields.putIfAbsent(field, value);
        if (previous == null) {
            return;
        }
        if (!previous.text().equals(value.text())) {
            conflicts.add(field);
        } else if (value.score() < previous.score()) {
            fields.put(field, value);
        }
    }

    private boolean matchesField(String field, String text) {
        return switch (field) {
            case "drugSpec" -> SPEC.matcher(text).matches();
            case "dosage" -> DOSAGE.matcher(text).matches();
            case "frequency" -> FREQUENCY.matcher(text).matches();
            case "route" -> ROUTE.matcher(text).matches();
            case "durationDays" -> DURATION.matcher(text).matches();
            default -> false;
        };
    }

    private boolean plausibleName(String text) {
        return NAME.matcher(text).matches() && !SPEC.matcher(text).matches() && !DURATION.matcher(text).matches()
                && !FREQUENCY.matcher(text).find() && !ROUTE.matcher(text).matches() && !DOSAGE_IN_USAGE.matcher(text).find()
                && text.codePoints().anyMatch(Character::isLetter);
    }

    private boolean looksLikeMedicineValue(String text) {
        return SPEC.matcher(text).matches() || DURATION.matcher(text).matches()
                || FREQUENCY.matcher(text).find() || ROUTE.matcher(text).find() || DOSAGE_IN_USAGE.matcher(text).find();
    }

    private boolean hasMedicineEvidence(String text) {
        return looksLikeMedicineValue(text) || MEDICINE_FORM.matcher(text).find();
    }

    private OcrService.OcrResult result(Draft draft) {
        String text = String.join("\n", draft.medicationLines);
        if (draft.items.isEmpty()) {
            String reason = draft.failureReason == null ? "OCR_MEDICATION_LAYOUT_UNSUPPORTED" : draft.failureReason;
            return OcrService.OcrResult.reviewRequired(text.isEmpty() ? null : text, reason);
        }
        List<String> warnings = draft.failureReason == null ? List.of() : List.of(OcrService.PARTIAL_RECOGNITION);
        BigDecimal confidence = draft.items.stream().map(OcrService.OcrItem::getConfidence)
                .min(BigDecimal::compareTo).orElse(BigDecimal.ZERO);
        try {
            Map<String, Object> payload = new LinkedHashMap<>(Map.of("rawText", text, "items", draft.items, "overallConfidence", confidence));
            if (!warnings.isEmpty()) {
                payload.put("reviewWarnings", warnings);
            }
            return OcrService.OcrResult.success(text, draft.items, confidence, objectMapper.writeValueAsString(payload), warnings);
        } catch (Exception ex) {
            return OcrService.OcrResult.failure("OCR_SERIALIZATION_FAILED");
        }
    }

    private List<List<TextBlock>> rows(List<TextBlock> blocks) {
        List<List<TextBlock>> rows = new ArrayList<>();
        for (TextBlock block : blocks.stream().sorted(Comparator.comparingDouble(TextBlock::y).thenComparingDouble(TextBlock::x)).toList()) {
            List<TextBlock> last = rows.isEmpty() ? null : rows.get(rows.size() - 1);
            if (last == null || Math.abs(block.y() - last.get(0).y()) > Math.min(block.height(), last.get(0).height()) * 0.45) {
                last = new ArrayList<>();
                rows.add(last);
            }
            last.add(block);
        }
        rows.forEach(row -> row.sort(Comparator.comparingDouble(TextBlock::x)));
        return rows;
    }

    private static String field(String text) {
        return switch (text.replaceAll("\\s+", "")) {
            case "药品名称", "药名" -> "drugName";
            case "规格" -> "drugSpec";
            case "剂量", "单次剂量", "每次用量" -> "dosage";
            case "频次" -> "frequency";
            case "用法" -> "usage";
            case "给药途径", "途径" -> "route";
            case "疗程" -> "durationDays";
            default -> null;
        };
    }
}
