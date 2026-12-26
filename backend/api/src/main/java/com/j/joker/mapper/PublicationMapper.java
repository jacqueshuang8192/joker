package com.j.joker.mapper;

import java.util.Date;
import java.util.List;
import java.time.LocalDateTime;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import org.apache.ibatis.annotations.Param;

public interface PublicationMapper {
    // 强类型投影保留旧后台的下划线字段和空值，避免自动 Map 映射改写编辑主键。
    @JsonInclude(JsonInclude.Include.ALWAYS)
    record Announcement(@JsonProperty("record_id") long id, String name, String type, String content,
                        @JsonProperty("start_date") LocalDateTime start, @JsonProperty("end_date") LocalDateTime end,
                        String status, @JsonProperty("rich_content") String richContent, String phase) {}

    List<Announcement> announcements(@Param("before") long before, @Param("phase") String phase, @Param("now") Date now,
                                     @Param("key") String key, @Param("category") String category);
    int visit(@Param("article") long article, @Param("token") String token);
}
