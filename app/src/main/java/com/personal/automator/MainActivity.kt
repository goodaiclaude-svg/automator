package com.personal.automator

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.MotionEvent
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {

    private lateinit var categories: TagCategoryManager
    private var editingName: String? = null

    @SuppressLint("ClickableViewAccessibility")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        categories = TagCategoryManager(this)

        findViewById<Button>(R.id.accessibilityButton).setOnClickListener {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }
        findViewById<Button>(R.id.overlayButton).setOnClickListener {
            openOverlaySettings()
        }

        val bubbleSwitch = findViewById<Switch>(R.id.bubbleSwitch)
        bubbleSwitch.isChecked = FloatingBubble.isShowing
        bubbleSwitch.setOnCheckedChangeListener { _, checked ->
            if (!checked) {
                FloatingBubble.hide(this)
            } else if (Settings.canDrawOverlays(this)) {
                FloatingBubble.show(this)
            } else {
                bubbleSwitch.isChecked = false
                openOverlaySettings()
            }
        }

        val editor = findViewById<EditText>(R.id.scriptEditor)
        editor.setText(ScriptEngineManager.loadScript(this))
        editor.setOnTouchListener { view, event ->
            // Let the editor scroll inside the outer ScrollView.
            view.parent.requestDisallowInterceptTouchEvent(event.action != MotionEvent.ACTION_UP)
            false
        }
        findViewById<Button>(R.id.saveScriptButton).setOnClickListener {
            ScriptEngineManager.saveScript(this, editor.text.toString())
            toast("Script saved")
        }

        findViewById<Button>(R.id.saveCategoryButton).setOnClickListener { saveCategory() }

        findViewById<Button>(R.id.importTemplateButton).setOnClickListener {
            if (findViewById<EditText>(R.id.templateName).text.isBlank()) {
                toast("Enter a template name first")
            } else {
                val intent = Intent(Intent.ACTION_OPEN_DOCUMENT)
                    .addCategory(Intent.CATEGORY_OPENABLE)
                    .setType("image/*")
                startActivityForResult(intent, REQUEST_TEMPLATE)
            }
        }

        showCategories()
    }

    override fun onResume() {
        super.onResume()
        val accessibility = if (AutomationAccessibilityService.instance != null) "ON" else "OFF"
        val overlay = if (Settings.canDrawOverlays(this)) "ON" else "OFF"
        findViewById<TextView>(R.id.statusText).text =
            "Accessibility: $accessibility   Overlay: $overlay"
        val logView = findViewById<TextView>(R.id.logText)
        logView.text = ScriptEngineManager.logText()
        ScriptEngineManager.logListener = { logView.text = ScriptEngineManager.logText() }
    }

    override fun onPause() {
        ScriptEngineManager.logListener = null
        super.onPause()
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQUEST_TEMPLATE && resultCode == RESULT_OK) {
            val uri = data?.data ?: return
            val name = findViewById<EditText>(R.id.templateName).text.toString()
            val bitmap = contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it)
            }
            if (bitmap != null && ScreenMatcher.saveTemplate(this, name, bitmap)) {
                toast("Template saved")
            } else {
                toast("Could not read that image")
            }
        }
    }

    private fun openOverlaySettings() {
        startActivity(
            Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:$packageName")
            )
        )
    }

    private fun saveCategory() {
        val nameField = findViewById<EditText>(R.id.categoryName)
        val keywordField = findViewById<EditText>(R.id.categoryKeywords)
        val name = nameField.text.toString().trim()
        val keywords = keywordField.text.toString()
            .split(",", "\n")
            .map { it.trim() }
            .filter { it.isNotEmpty() }
        if (name.isEmpty() || keywords.isEmpty()) {
            toast("Enter a name and at least one keyword")
            return
        }
        val original = editingName
        val clash = categories.find(name)
        if (original != null && clash != null && !clash.name.equals(original, ignoreCase = true)) {
            toast("That name is already used")
            return
        }
        val existing = categories.find(original ?: name)
        categories.save(Category(name, keywords, existing?.enabled ?: true), original)
        editingName = null
        nameField.setText("")
        keywordField.setText("")
        showCategories()
    }

    private fun showCategories() {
        val list = findViewById<LinearLayout>(R.id.categoryList)
        list.removeAllViews()
        for (category in categories.getAll()) {
            val toggle = Switch(this)
            toggle.text = "${category.name}\n${category.keywords.joinToString(", ")}"
            toggle.isChecked = category.enabled
            toggle.setPadding(0, 24, 0, 8)
            toggle.setOnCheckedChangeListener { _, checked ->
                categories.setEnabled(category.name, checked)
            }

            val edit = Button(this)
            edit.text = "Edit"
            edit.setOnClickListener {
                editingName = category.name
                findViewById<EditText>(R.id.categoryName).setText(category.name)
                findViewById<EditText>(R.id.categoryKeywords)
                    .setText(category.keywords.joinToString(", "))
            }

            val delete = Button(this)
            delete.text = "Delete"
            delete.setOnClickListener {
                categories.delete(category.name)
                if (editingName == category.name) editingName = null
                showCategories()
            }

            val buttons = LinearLayout(this)
            buttons.addView(edit)
            buttons.addView(delete)
            list.addView(toggle)
            list.addView(buttons)
        }
    }

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }

    companion object {
        private const val REQUEST_TEMPLATE = 1
    }
}
