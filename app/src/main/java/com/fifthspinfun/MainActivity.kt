package com.fifthspinfun

import android.app.Activity
import android.os.Bundle
import android.widget.Button

/**
 * 应用主入口 Activity。
 *
 * 负责加载布局与音色切换按钮的接线，所有五度圈交互逻辑仍封装在
 * CircleOfFifthsView 中。
 */
class MainActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // 加载布局，浅色背景 + 居中的五度圈控件
        setContentView(R.layout.activity_main)

        val circleView = findViewById<CircleOfFifthsView>(R.id.circle_of_fifths_view)
        val btnPiano = findViewById<Button>(R.id.btn_piano)
        val btnAcoustic = findViewById<Button>(R.id.btn_acoustic)
        val btnElectric = findViewById<Button>(R.id.btn_electric)

        val timbreButtons = listOf(btnPiano, btnAcoustic, btnElectric)

        fun selectTimbre(index: Int) {
            circleView.setTimbre(index)
            timbreButtons.forEachIndexed { i, button ->
                button.isSelected = (i == index)
            }
        }

        // 默认选中钢琴
        selectTimbre(0)

        btnPiano.setOnClickListener { selectTimbre(0) }
        btnAcoustic.setOnClickListener { selectTimbre(1) }
        btnElectric.setOnClickListener { selectTimbre(2) }
    }
}
