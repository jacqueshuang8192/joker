package com.j.joker.model;

import com.mybatisflex.annotation.Column;
import com.mybatisflex.annotation.Id;
import com.mybatisflex.annotation.Table;

import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Table("joker_douniu_room_password")
public class DouniuRoomPassword {
    @Id
    @Column("activity_id")
    private Long activityId;

    @Column("password_hash")
    private String passwordHash;
}
