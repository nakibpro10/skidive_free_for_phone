package com.example.live

import com.example.data.AppSettings
import com.example.data.ThinkingLevel
import org.json.JSONArray
import org.json.JSONObject

object ToolDeclarations {
    val QUIET_LIST: Set<String> = setOf(
        "open_app", "list_apps", "close_app", "open_path", "list_folder",
        "search_files", "read_text_file", "write_text_file", "create_folder",
        "copy_path", "move_path", "delete_path", "read_screen_text",
        "start_task", "update_task", "ask_user", "finish_task", "open_url",
        "wait_for", "clipboard", "remember", "forget", "save_routine",
        "run_routine", "watch_screen"
    )

    val IMMEDIATE_TOOLS: Set<String> = setOf(
        "start_task", "update_task", "ask_user", "finish_task", "remember",
        "forget", "save_routine", "run_routine", "watch_screen", "correct_point"
    )

    val DRAWING_TOOLS: Set<String> = setOf("draw_annotation", "clear_annotations")

    fun behaviorFor(toolName: String, settings: AppSettings, caps: ModelCapabilities): String? {
        if (!caps.asyncTools) return null
        return if (settings.quietMode &&
            settings.thinkingLevel == ThinkingLevel.MINIMAL &&
            toolName in QUIET_LIST
        ) "BLOCKING" else "NON_BLOCKING"
    }

    fun buildDeclarationsArray(settings: AppSettings, caps: ModelCapabilities): JSONArray {
        val list = listOf(
            phoneActions(),
            correctPoint(),
            refinePoint(),
            tapElement(),
            fillForm(),
            readScreenText(),
            waitFor(),
            openApp(),
            listApps(),
            closeApp(),
            openUrl(),
            openPath(),
            listFolder(),
            searchFiles(),
            readTextFile(),
            writeTextFile(),
            createFolder(),
            copyPath(),
            movePath(),
            deletePath(),
            drawAnnotation(),
            clearAnnotations(),
            startTask(),
            updateTask(),
            askUser(),
            finishTask(),
            remember(),
            forget(),
            saveRoutine(),
            runRoutine(),
            clipboard(),
            watchScreen()
        )
        val arr = JSONArray()
        for (decl in list) {
            val name = decl.getString("name")
            val behavior = behaviorFor(name, settings, caps)
            if (behavior != null) {
                decl.put("behavior", behavior)
            }
            arr.put(decl)
        }
        return arr
    }

    private fun fn(
        name: String,
        description: String,
        properties: JSONObject = JSONObject(),
        required: List<String> = emptyList()
    ): JSONObject {
        val obj = JSONObject()
            .put("name", name)
            .put("description", description)
        if (properties.length() > 0 || required.isNotEmpty()) {
            val params = JSONObject()
                .put("type", "OBJECT")
                .put("properties", properties)
            if (required.isNotEmpty()) {
                val reqArr = JSONArray()
                required.forEach { reqArr.put(it) }
                params.put("required", reqArr)
            }
            obj.put("parameters", params)
        }
        return obj
    }

    private fun str(desc: String? = null, enumVals: List<String>? = null): JSONObject =
        JSONObject().put("type", "STRING").apply {
            if (desc != null) put("description", desc)
            if (enumVals != null) put("enum", JSONArray(enumVals))
        }

    private fun num(desc: String? = null): JSONObject =
        JSONObject().put("type", "NUMBER").apply { if (desc != null) put("description", desc) }

    private fun bool(desc: String? = null): JSONObject =
        JSONObject().put("type", "BOOLEAN").apply { if (desc != null) put("description", desc) }

    private fun strArray(desc: String? = null): JSONObject =
        JSONObject().put("type", "ARRAY").put("items", JSONObject().put("type", "STRING")).apply {
            if (desc != null) put("description", desc)
        }

    private fun phoneActions(): JSONObject {
        val actionProps = JSONObject()
            .put("type", str(enumVals = listOf("tap", "double_tap", "long_press", "swipe", "scroll", "drag", "type", "press", "wait")))
            .put("x", num("X on the 0-1000 grid of the newest frame."))
            .put("y", num("Y on the 0-1000 grid of the newest frame."))
            .put("x2", num("End X for swipe and drag."))
            .put("y2", num("End Y for swipe and drag."))
            .put("text", str("Text to type."))
            .put("replace", bool("For type: replace the field's text instead of adding to it."))
            .put("key", str(enumVals = listOf("back", "home", "recents", "notifications", "quick_settings", "enter", "select_all", "copy", "cut", "paste", "clear")))
            .put("direction", str("For scroll: which way the content moves into view.", listOf("up", "down", "left", "right")))
            .put("amount", num("Scroll steps, default 3."))
            .put("ms", num("Long press and swipe duration; wait time, at most 10000."))
            .put("target", str("For tap, double_tap, long_press and type: always give it. A few words naming what you tap, the text on the button or control if it has any. The tap is checked against this name."))
        val actionsSchema = JSONObject()
            .put("type", "ARRAY")
            .put("items", JSONObject()
                .put("type", "OBJECT")
                .put("properties", actionProps)
                .put("required", JSONArray(listOf("type"))))
        val props = JSONObject()
            .put("goal", str("A few words saying what this batch does."))
            .put("actions", actionsSchema)
        return fn(
            "phone_actions",
            "Runs touch and typing actions on the user's phone screen, in order. Use it for everything on screen: tapping buttons, typing into fields, scrolling, swiping, dragging, long presses and the keys back, home, recents, notifications and enter. Send only the actions of the next visible step (usually 1 to 3), then wait for the result and the fresh frame that follows, and check that the step worked before deciding what comes next.",
            props,
            listOf("actions")
        )
    }

    private fun correctPoint() = fn(
        "correct_point",
        "Answers a zoomed view of the screen that was shown to you: the position of the thing to tap on the 0–1000 grid of that picture, or found=false when it is not in the picture. Call it as soon as a zoomed view is shown, and call nothing else.",
        JSONObject()
            .put("x", num("X on the 0-1000 grid of the zoomed picture."))
            .put("y", num("Y on the 0-1000 grid of the zoomed picture."))
            .put("found", bool("False when the thing is not in the picture, or when the tap already did its work."))
            .put("question", num("The number of the question shown to you with the picture: copy it from the question.")),
        listOf("x", "y")
    )

    private fun refinePoint() = fn(
        "refine_point",
        "Gives you the exact position of a control on the screen. Call it with your best guess of where the control is, and the control's name: you are shown a zoomed view of that area and the answer is the position on the 0–1000 grid of the screen frame, which you then tap with phone_actions. Use it when a tap at a point did not work, when the result says not to tap a point again, or before tapping something small.",
        JSONObject()
            .put("x", num("Best guess X on the 0-1000 grid."))
            .put("y", num("Best guess Y on the 0-1000 grid."))
            .put("target", str("The control's name.")),
        listOf("x", "y")
    )

    private fun tapElement() = fn(
        "tap_element",
        "Taps a control by its name, found in the accessibility tree of the screen: a button, link, checkbox, switch, radio button, tab, menu item, list item or field. Exact, with no coordinates and no zoom. Use it whenever the control shows a name or text. When several controls have that name, give role, or nth (1 = the first from the top). If nothing matches, the answer lists the closest names.",
        JSONObject()
            .put("name", str("Name or text of the control."))
            .put("role", str(enumVals = listOf("button", "link", "checkbox", "switch", "radio", "tab", "menu", "item", "field", "combo")))
            .put("nth", num("1 = the first matching control from the top.")),
        listOf("name")
    )

    private fun fillForm(): JSONObject {
        val itemSchema = JSONObject()
            .put("type", "OBJECT")
            .put("properties", JSONObject().put("label", str()).put("value", str()))
            .put("required", JSONArray(listOf("label", "value")))
        return fn(
            "fill_form",
            "Fills several fields of a form in one call, each found by its label in the accessibility tree of the screen. A text field gets the value (its old text is replaced); a checkbox or switch is turned on with true and off with false; a drop-down is opened and the option with that text is chosen. Much faster than one call per field. It never submits: press the submit button afterwards with tap_element.",
            JSONObject().put("fields", JSONObject().put("type", "ARRAY").put("items", itemSchema)),
            listOf("fields")
        )
    }

    private fun readScreenText() = fn(
        "read_screen_text",
        "Reads the screen from the accessibility tree of Android: its buttons, links, fields with their values, checkboxes and switches, list items and text, each with its exact position on the 0–1000 grid of the newest frame. Use it to read text exactly (messages, questions and answers on a web page, results, labels, small print), to get the exact position of a control before you tap it, and whenever the frame is hard to read. Give query to list only the items that contain those words.",
        JSONObject()
            .put("query", str("Optional filter text."))
            .put("x", num("Optional X to read the window at that point."))
            .put("y", num("Optional Y to read the window at that point."))
    )

    private fun waitFor() = fn(
        "wait_for",
        "Waits until the screen is ready instead of acting too early: until a text appears on the screen (or, with gone = true, disappears, like a loading message), or, without text, until the screen stops changing. Call it after a tap or open_url that loads a page or opens an app. Returns as soon as the screen is ready, with a fresh screenshot.",
        JSONObject()
            .put("text", str("Text to wait for."))
            .put("gone", bool("True to wait until text disappears."))
            .put("seconds", num("1 to 15 seconds, default 8."))
    )

    private fun openApp() = fn(
        "open_app",
        "Opens an app installed on the phone, or brings it to the front when it is already open. Give its name as the phone shows it (for example YouTube, WhatsApp, Telegram, Chrome, Settings, Camera). If no app matches, the answer lists the closest names.",
        JSONObject().put("name", str("App name.")),
        listOf("name")
    )

    private fun listApps() = fn(
        "list_apps",
        "Lists the apps installed on the phone that can be opened, and says which app is in front now. Give query to list only the apps whose name contains it.",
        JSONObject().put("query", str("Optional filter text."))
    )

    private fun closeApp() = fn(
        "close_app",
        "Closes an app: removes it from the recent apps, the way the user swipes it away. Match it by its name. Unsaved work in that app may be lost, so say what you are closing first if the user did not ask for it.",
        JSONObject().put("name", str("App name.")),
        listOf("name")
    )

    private fun openUrl() = fn(
        "open_url",
        "Opens a web page in the user's default browser, straight at the address: faster and more reliable than tapping the address bar and typing. Use it for every website, and to search the web: open a search page such as https://www.google.com/search?q=your+words or https://duckduckgo.com/?q=your+words, then read the results with read_screen_text. Only http and https addresses.",
        JSONObject().put("url", str("http or https URL.")),
        listOf("url")
    )

    private fun openPath() = fn(
        "open_path",
        "Opens a file in the phone's storage with the app Android uses for it (a picture in the gallery, a PDF in a PDF reader).",
        JSONObject().put("path", str("Absolute path under /storage/emulated/0.")),
        listOf("path")
    )

    private fun listFolder() = fn(
        "list_folder",
        "Lists the files and folders in a folder.",
        JSONObject().put("path", str("Absolute folder path under /storage/emulated/0.")),
        listOf("path")
    )

    private fun searchFiles() = fn(
        "search_files",
        "Finds files and folders whose name contains the given text, starting in a folder.",
        JSONObject()
            .put("folder", str("Starting folder path."))
            .put("query", str("Name substring to search for."))
            .put("recursive", bool("Search subfolders (default true).")),
        listOf("folder", "query")
    )

    private fun readTextFile() = fn(
        "read_text_file",
        "Reads a text file and returns its text.",
        JSONObject()
            .put("path", str("Absolute file path."))
            .put("max_chars", num("Maximum characters to read (default 20000).")),
        listOf("path")
    )

    private fun writeTextFile() = fn(
        "write_text_file",
        "Writes text to a file. An existing file is replaced unless append is true.",
        JSONObject()
            .put("path", str("Absolute file path."))
            .put("text", str("Text to write."))
            .put("append", bool("Append instead of replacing.")),
        listOf("path", "text")
    )

    private fun createFolder() = fn(
        "create_folder",
        "Creates a folder, together with any missing parent folders.",
        JSONObject().put("path", str("Absolute folder path.")),
        listOf("path")
    )

    private fun copyPath() = fn(
        "copy_path",
        "Copies a file or a whole folder.",
        JSONObject()
            .put("from", str("Source path."))
            .put("to", str("Destination path.")),
        listOf("from", "to")
    )

    private fun movePath() = fn(
        "move_path",
        "Moves or renames a file or a whole folder.",
        JSONObject()
            .put("from", str("Source path."))
            .put("to", str("Destination path.")),
        listOf("from", "to")
    )

    private fun deletePath() = fn(
        "delete_path",
        "Deletes a file or folder for good. Say what will be deleted and get the user's yes first, then call this with confirm set to true. A folder needs recursive set to true.",
        JSONObject()
            .put("path", str("Absolute path."))
            .put("confirm", bool("Must be true after the user agreed."))
            .put("recursive", bool("Required to delete a folder.")),
        listOf("path", "confirm")
    )

    private fun drawAnnotation() = fn(
        "draw_annotation",
        "Draws on top of the user's screen to show or teach something: a rectangle or circle around a control, an arrow that points at it, and a short label. Coordinates are positions on the 0–1000 grid of the newest screen frame. The drawing fades after a few seconds.",
        JSONObject()
            .put("shape", str(enumVals = listOf("rect", "circle", "arrow")))
            .put("x", num())
            .put("y", num())
            .put("x2", num())
            .put("y2", num())
            .put("label", str())
            .put("color", str(enumVals = listOf("red", "yellow", "green", "blue")))
            .put("seconds", num("Default 8.")),
        listOf("shape", "x", "y", "x2", "y2")
    )

    private fun clearAnnotations() = fn(
        "clear_annotations",
        "Removes every drawing from the screen."
    )

    private fun startTask() = fn(
        "start_task",
        "Starts a long task. Call it first when the request needs many steps, several pages or screens, or research: for example answering the questions of a website page after page, signing up somewhere and setting things up, filling in long forms, finding and comparing information online, anything that goes on until something is finished. Do not use it for short requests that take one to about five actions (open an app or a page, tap or type something): do those directly. The app keeps the list on the screen and in your instructions, so it is never forgotten, and reminds you of the next step until you call finish_task.",
        JSONObject()
            .put("goal", str("The whole task in one sentence, in the user's words."))
            .put("steps", strArray("The steps in order, a few words each (at most 20). Steps you cannot know yet, like the pages to come, are added later with update_task.")),
        listOf("goal", "steps")
    )

    private fun updateTask() = fn(
        "update_task",
        "Updates the list of the long task: mark the step you just finished, save something you must remember for later (an answer, a result with its link, a name), add steps you discovered, re-plan, or pause when the user asks you to wait. Call it after every finished step; it is answered at once.",
        JSONObject()
            .put("completed", num("1-based step number just finished."))
            .put("note", str("Something to remember for the rest of the task: findings with their links, answers, account names. Never passwords."))
            .put("add_steps", strArray())
            .put("replace_steps", strArray("A new plan: replaces every step that is not done yet."))
            .put("skip", num("1-based step number to skip."))
            .put("current", num("1-based step number now working on."))
            .put("pause", bool())
            .put("resume", bool())
    )

    private fun askUser() = fn(
        "ask_user",
        "Asks the user something you cannot decide or find out yourself, and pauses the long task until they answer: details only they know (which account, name, address or option to use), a password, a captcha or a code sent to them, a choice that is clearly theirs, or a yes before something that cannot be undone (submitting, sending, paying, deleting). Say the question out loud in one short sentence as well. Never ask about things you can decide yourself.",
        JSONObject().put("question", str("Short question for the user.")),
        listOf("question")
    )

    private fun finishTask() = fn(
        "finish_task",
        "Ends the long task. Call it when every step is done and the newest frame shows the result, or when the task cannot be finished. While steps are still open the first call is refused with the list. Give the result in summary: for research the full answer with names, numbers and links. Then tell the user the outcome in one or two short sentences.",
        JSONObject()
            .put("success", bool())
            .put("summary", str()),
        listOf("success", "summary")
    )

    private fun remember() = fn(
        "remember",
        "Saves a fact or preference about the user for every future session: their name, e-mail address, favourite apps, how they like things done. Call it when the user says remember, or tells you something lasting about themselves. Never passwords, PINs, codes or card numbers. Answered at once.",
        JSONObject().put("fact", str("One short sentence, for example: The user's e-mail address is name@example.com.")),
        listOf("fact")
    )

    private fun forget() = fn(
        "forget",
        "Removes a saved fact when the user asks you to forget it. Answered at once.",
        JSONObject()
            .put("number", num("The number of the fact in the list in your instructions."))
            .put("fact", str("Or some words of the fact to remove."))
    )

    private fun saveRoutine() = fn(
        "save_routine",
        "Saves a routine: a named list of steps that can be run again later, for example a morning routine, or the steps of a task the user wants repeated. A routine with the same name is replaced. Answered at once.",
        JSONObject()
            .put("name", str())
            .put("goal", str())
            .put("steps", strArray("At most 20 steps.")),
        listOf("name", "steps")
    )

    private fun runRoutine() = fn(
        "run_routine",
        "Runs a saved routine: it starts a long task with the routine's steps, which you then work through as usual. Use it when the user asks for a routine by name. Answered at once.",
        JSONObject().put("name", str()),
        listOf("name")
    )

    private fun clipboard() = fn(
        "clipboard",
        "With text: puts the text on the clipboard so that the user can paste it anywhere (a result, a list, an address). Without text: reads what is on the clipboard, when the user says they copied something (Android allows this only while this app is in front).",
        JSONObject().put("text", str("Text to copy to clipboard."))
    )

    private fun watchScreen() = fn(
        "watch_screen",
        "Keeps watching the screen for a standing job and wakes you whenever it changes, so that you act on new things by yourself without the user asking again: answer every new message or question in a chat, react when a download, upload or render finishes, when a price, a status or a page changes, when an e-mail arrives. Call it once the screen is ready (the app and the chat open and in front) and you have handled what is already there. While it runs the app sends you a message each time the watched app changes: then look at the newest frame and act. Call it with stop = true when the user says to stop. Answered at once.",
        JSONObject()
            .put("goal", str("What to do whenever something new appears, in one sentence, for example: answer every new question from Rahim in Telegram and send the answer."))
            .put("look_for", str("Optional: what counts as new, for example: a new message from Rahim."))
            .put("app", str("Optional: the name of the app to watch. Leave it out to watch the app in front; screen watches the whole screen whatever app is in front."))
            .put("minutes", num("Optional: how long to keep watching, 1 to 480 minutes. Leave it out for the user's setting."))
            .put("stop", bool("true ends the watching."))
    )
}
