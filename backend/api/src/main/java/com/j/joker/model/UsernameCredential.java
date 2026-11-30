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
@Table("t_username_credential")
public class UsernameCredential {
    @Id private String username;

    @Column("user_id")
    private Long userId;

    @Column("password_hash")
    private String passwordHash;

    // 历史账号首次领取恢复码前，这一列为 NULL。
    @Column("recovery_hash")
    private byte[] recoveryHash;
}
