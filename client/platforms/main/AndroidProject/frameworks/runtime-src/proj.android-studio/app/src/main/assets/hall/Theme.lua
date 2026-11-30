-- 强运横屏界面共用色板。纸面使用墨色正文，深底使用纸白文字，朱砂用于主操作。
local rgb = cc.c3b
return {
    ink = rgb(23, 35, 45), surface = rgb(36, 51, 62), raised = rgb(52, 70, 81),
    paper = rgb(242, 232, 212), paperAlt = rgb(228, 215, 187), field = rgb(251, 246, 234),
    muted = rgb(85, 89, 80), lightMuted = rgb(201, 192, 170),
    -- 深底分隔和纸面边缘用低反差灰，铜色只落在需要强调的边角。
    darkEdge = rgb(78, 88, 91), paperEdge = rgb(181, 172, 151),
    brass = rgb(218, 186, 131), line = rgb(161, 139, 102),
    accent = rgb(144, 62, 49), accentPressed = rgb(113, 49, 39), danger = rgb(140, 48, 41),
    font = "hall/res/font/wryh.ttf", titleFont = "hall/res/font/fzcy.ttf"
}
