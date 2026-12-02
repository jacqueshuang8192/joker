package com.j.joker.operations;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Set;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** 公告只保存段落、标题、列表项及加粗文字，客户端无需解析 HTML。 */
record AnnouncementText(String rich, String plain) {
    private static final ObjectMapper JSON = new ObjectMapper()
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .enable(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY);
    private static final Set<String> BLOCKS = Set.of("paragraph", "heading", "bullet");

    static AnnouncementText parse(String source) {
        check(source != null && source.length() <= 64000);
        JsonNode doc;
        try {
            doc = JSON.readTree(source);
        } catch (java.io.IOException e) {
            throw invalid();
        }
        check(doc != null && doc.isObject() && doc.size() == 2 && "doc".equals(doc.path("type").asText()));
        JsonNode blocks = doc.path("content");
        check(blocks.isArray() && !blocks.isEmpty() && blocks.size() <= 2000);
        var plain = new StringBuilder();
        boolean hasText = false;
        for (int i = 0; i < blocks.size(); i++) {
            JsonNode block = blocks.get(i);
            String type = block.path("type").asText();
            check(BLOCKS.contains(type) && block.size() == (block.has("content") ? 2 : 1));
            if (i > 0) plain.append('\n');
            if (type.equals("bullet")) plain.append("• ");
            if (!block.has("content")) continue;
            JsonNode runs = block.get("content");
            check(runs.isArray());
            for (JsonNode run : runs) {
                check("text".equals(run.path("type").asText()) && run.path("text").isTextual()
                        && run.size() == (run.has("marks") ? 3 : 2));
                if (run.has("marks")) {
                    JsonNode marks = run.get("marks");
                    check(marks.isArray() && marks.size() == 1 && marks.get(0).size() == 1
                            && "bold".equals(marks.get(0).path("type").asText()));
                }
                String text = run.get("text").textValue();
                check(!text.isEmpty() && text.chars().noneMatch(c -> c < 32 && c != '\t'));
                plain.append(text);
                hasText |= !text.isBlank();
            }
        }
        check(hasText && plain.length() <= 2000);
        return new AnnouncementText(doc.toString(), plain.toString());
    }

    private static void check(boolean value) {
        if (!value) throw invalid();
    }
    private static ResponseStatusException invalid() {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, "公告正文需在 2000 字以内，并使用编辑器支持的格式");
    }
}
