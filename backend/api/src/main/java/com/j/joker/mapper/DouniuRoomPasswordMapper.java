package com.j.joker.mapper;

import com.j.joker.model.DouniuRoomPassword;
import com.j.joker.rooms.application.RoomPasswords;
import com.mybatisflex.core.BaseMapper;

public interface DouniuRoomPasswordMapper extends BaseMapper<DouniuRoomPassword>, RoomPasswords {
    @Override
    default String find(long activity) {
        var row = selectOneById(activity);
        return row == null ? null : row.getPasswordHash();
    }

    @Override
    default void insert(long activity, String hash) {
        insertWithPk(new DouniuRoomPassword(activity, hash));
    }
}
