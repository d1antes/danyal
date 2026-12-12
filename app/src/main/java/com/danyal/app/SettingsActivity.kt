package com.danyal.app

import android.app.Activity
import android.content.SharedPreferences
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

class SettingsActivity : Activity() {

    private lateinit var prefs: SharedPreferences
    private val fields = mutableMapOf<String, EditText>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = getSharedPreferences("danyal", MODE_PRIVATE)
        Warp.loadPrefs(this)

        val junk = Warp.junkProfiles().first()

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFF000000.toInt())
            setPadding(dp(26), dp(16), dp(26), dp(26))
        }
        root.addView(topBar())

        root.addView(TextView(this).apply {
            text = "НАСТРОЙКИ"
            textSize = 25f
            setTextColor(0xFFFFFFFF.toInt())
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            letterSpacing = 0.14f
            setPadding(0, dp(16), 0, 0)
        })
        root.addView(TextView(this).apply {
            text = "В полях — то, с чем приложение работает сейчас.\nМеняй только при необходимости."
            textSize = 11.5f
            setTextColor(0xFF6E6E6E.toInt())
            setPadding(0, dp(10), 0, 0)
            setLineSpacing(dp(3).toFloat(), 1f)
        })

        section(root, "СЕЙЧАС ИСПОЛЬЗУЕТСЯ")
        info(root, "Протокол", "AmneziaWG")
        info(root, "Адрес · MTU · DNS", "${Warp.addressV4} · ${Warp.mtu} · ${Warp.dns}")
        info(root, "Мусор", "Jc=${junk.jc} · Jmin=${junk.min} · Jmax=${junk.max}")
        info(root, "Заголовки / паддинги", "H 1,2,3,4 · S 0,0,0,0")
        val last = prefs.getString("warp_best_any", null)
        info(
            root,
            "Последний сервер",
            if (last != null) last.substringBefore("|") + ":" + last.split("|").getOrNull(1)
            else "ещё не найден"
        )

        section(root, "СЕРВЕР")
        field(root, "cfg_endpoint", "Endpoint IP (пусто = автоподбор)", prefs.getString("cfg_endpoint", "")!!, false)
        field(
            root,
            "cfg_port",
            "Порт",
            prefs.getString("cfg_port", "")!!.ifBlank { "2408" },
            true,
            hintText = "2408"
        )

        section(root, "МУСОР — AMNEZIAWG")
        field(root, "cfg_jc", "Jc", prefs.getString("cfg_jc", "")!!.ifBlank { junk.jc.toString() }, true)
        field(root, "cfg_jmin", "Jmin", prefs.getString("cfg_jmin", "")!!.ifBlank { junk.min.toString() }, true)
        field(root, "cfg_jmax", "Jmax", prefs.getString("cfg_jmax", "")!!.ifBlank { junk.max.toString() }, true)

        section(root, "СЕТЬ")
        field(root, "cfg_dns", "DNS", prefs.getString("cfg_dns", "")!!.ifBlank { Warp.dns }, false)
        field(root, "cfg_mtu", "MTU", prefs.getString("cfg_mtu", "")!!.ifBlank { Warp.mtu.toString() }, true)

        val save = Button(this).apply {
            text = "СОХРАНИТЬ"
            textSize = 12f
            letterSpacing = 0.18f
            setTextColor(0xFF000000.toInt())
            background = getDrawable(R.drawable.btn_white)
            stateListAnimator = null
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(54)).apply {
                topMargin = dp(30)
            }
            setOnClickListener { saveAndExit() }
        }
        root.addView(save)

        val reset = Button(this).apply {
            text = "СБРОСИТЬ ВСЁ"
            textSize = 10f
            letterSpacing = 0.18f
            setTextColor(0xFF6E6E6E.toInt())
            setBackgroundColor(0x00000000)
            stateListAnimator = null
            setOnClickListener {
                prefs.edit().apply {
                    fields.keys.forEach { remove(it) }
                }.apply()
                Warp.loadPrefs(this@SettingsActivity)
                recreate()
            }
        }
        root.addView(reset)

        val scroll = ScrollView(this).apply {
            addView(root)
            setBackgroundColor(0xFF000000.toInt())
        }
        setContentView(scroll)
    }

    private fun topBar(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        addView(FrameLayout(this@SettingsActivity).apply {
            layoutParams = LinearLayout.LayoutParams(dp(44), dp(44))
            setOnClickListener { finish() }
            addView(TextView(this@SettingsActivity).apply {
                text = "←"
                textSize = 19f
                setTextColor(0xFFF2F2F2.toInt())
                gravity = Gravity.CENTER
                layoutParams = FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
            })
        })
        addView(TextView(this@SettingsActivity).apply {
            text = "НАЗАД"
            textSize = 9f
            letterSpacing = 0.22f
            setTextColor(0xFF8A8A8A.toInt())
            setOnClickListener { finish() }
        })
        addView(android.view.View(this@SettingsActivity).apply {
            layoutParams = LinearLayout.LayoutParams(0, 1).apply { weight = 1f }
        })
        addView(TextView(this@SettingsActivity).apply {
            text = "DANYAL"
            textSize = 9f
            letterSpacing = 0.42f
            setTextColor(0xFF4A4A4A.toInt())
        })
    }

    private fun saveAndExit() {
        prefs.edit().apply {
            val base = Warp.JUNK_PROFILES.first()
            fields.forEach { (key, view) ->
                val value = view.text.toString().trim()
                val isDefaultJunk = when (key) {
                    "cfg_jc" -> value == base.jc.toString()
                    "cfg_jmin" -> value == base.min.toString()
                    "cfg_jmax" -> value == base.max.toString()
                    else -> false
                }
                if (value.isEmpty() || isDefaultJunk) remove(key) else putString(key, value)
            }
        }.apply()
        Warp.loadPrefs(this)
        finish()
    }

    private fun section(root: LinearLayout, name: String) {
        root.addView(TextView(this).apply {
            text = name
            textSize = 9f
            letterSpacing = 0.28f
            setTextColor(0xFFA8A8A8.toInt())
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            setPadding(0, dp(28), 0, dp(2))
        })
        root.addView(android.view.View(this).apply {
            setBackgroundColor(0xFF363636.toInt())
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1).apply {
                topMargin = dp(8)
            }
        })
    }

    private fun info(root: LinearLayout, label: String, value: String) {
        root.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(15), 0, dp(15))
            addView(TextView(this@SettingsActivity).apply {
                text = label
                textSize = 11f
                setTextColor(0xFF8C8C8C.toInt())
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    weight = 1f
                }
            })
            addView(TextView(this@SettingsActivity).apply {
                text = value
                textSize = 12.5f
                setTextColor(0xFFF2F2F2.toInt())
                gravity = Gravity.END
            })
        })
        root.addView(android.view.View(this).apply {
            setBackgroundColor(0xFF303030.toInt())
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1)
        })
    }

    private fun field(
        root: LinearLayout,
        key: String,
        label: String,
        value: String,
        numeric: Boolean,
        multiline: Boolean = false,
        hintText: String? = null
    ) {
        root.addView(TextView(this).apply {
            text = label.uppercase()
            textSize = 9f
            letterSpacing = 0.18f
            setTextColor(0xFF7A7A7A.toInt())
            setPadding(0, dp(16), 0, dp(6))
        })
        val input = EditText(this).apply {
            setText(value)
            if (hintText != null) hint = hintText
            textSize = 13.5f
            setTextColor(0xFFEDEDED.toInt())
            setHintTextColor(0xFF4A4A4A.toInt())
            background = getDrawable(R.drawable.input_field)
            setPadding(dp(14), dp(12), dp(14), dp(12))
            inputType = if (numeric) InputType.TYPE_CLASS_NUMBER else InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            if (multiline) {
                inputType = inputType or InputType.TYPE_TEXT_FLAG_MULTI_LINE
                minLines = 4
                gravity = Gravity.TOP or Gravity.START
            }
        }
        fields[key] = input
        root.addView(input)
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
}