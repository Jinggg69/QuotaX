package com.quotax.server.message;

import com.quotax.common.MessageConstants.Event;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
interface MessageMapper {
    // 使用业务事件的唯一编号入队，避免在消息表中复制预警内容。
    @Insert("INSERT INTO message_outbox (id, event_type) VALUES (#{id}, #{event})")
    void enqueue(@Param("id") String id, @Param("event") Event event);
}
