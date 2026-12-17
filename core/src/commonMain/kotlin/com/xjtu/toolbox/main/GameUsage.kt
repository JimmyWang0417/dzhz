package com.xjtu.toolbox.main

import com.xjtu.toolbox.nav.AppRoute

/** 真正落到了这一页（小游戏解锁、常用排序据此记）。 */
fun recordLanded(route: AppRoute) = com.xjtu.toolbox.game.GameStore.recordOpened(route.id)
