package app.convex

import androidx.compose.foundation.draganddrop.dragAndDropTarget
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.draganddrop.DragAndDropEvent
import androidx.compose.ui.draganddrop.DragAndDropTarget
import androidx.compose.ui.draganddrop.awtTransferable
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.*
import app.convex.app.*
import app.convex.core.*
import app.convex.ui.*
import kotlinx.coroutines.delay
import org.jetbrains.skia.Image
import java.awt.*
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.StringSelection
import java.awt.datatransfer.Transferable
import java.io.File
import java.io.RandomAccessFile
import java.util.UUID
import javax.swing.JFileChooser
import javax.swing.SwingUtilities
import javax.swing.UIManager
import kotlin.system.exitProcess

private val version = System.getProperty("convex.version") ?: "test"

fun main(args: Array<String>) {
    // Not in "Convex", which is where the installer puts the program itself.
    val home = File(System.getenv("LOCALAPPDATA") ?: "${System.getProperty("user.home")}/.local/share", "Convex Data").apply { mkdirs() }
    if ("--check" in args) exitProcess(Check.run(File(args.getOrNull(args.indexOf("--check") + 1) ?: home.path)))
    if ("--unmenu" in args) { RightClick(home).set(false); Startup().set(false); exitProcess(0) }
    val show = File(home, "show")
    val files = args.filter { !it.startsWith("--") }.map { File(it).absoluteFile }.filter(File::exists)
    if (files.isNotEmpty()) {
        val note = File(File(home, "inbox").apply { mkdirs() }, UUID.randomUUID().toString())
        val part = File("${note.path}.part").apply { writeText("\n" + files.joinToString("\n") { it.path } + "\n") }
        part.renameTo(File("${note.path}.txt"))
    }
    // Opening Convex again brings the running one to the front. The lock goes when the program does.
    val lock = RandomAccessFile(File(home, "lock"), "rw").channel.tryLock()
    if (lock == null) {
        show.createNewFile()
        return
    }
    show.delete()
    runCatching { UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName()) }
    val desk = Desk(home, Converter(Tools.find(), home), { SwingUtilities.invokeLater(it) })
    desk.start()
    run(desk, show, quiet = "--quiet" in args)
    // Keeps hold of the lock for as long as the window lives.
    lock.release()
    exitProcess(0)
}

@OptIn(ExperimentalComposeUiApi::class)
private fun run(desk: Desk, show: File, quiet: Boolean) = application {
    val icon = remember { BitmapPainter(picture("convex.png").toComposeImageBitmap()) }
    val tray = rememberTrayState()
    var visible by remember { mutableStateOf(!quiet) }
    var wanted by remember { mutableStateOf(0) }
    val room = remember { GraphicsEnvironment.getLocalGraphicsEnvironment().maximumWindowBounds }
    val place = rememberWindowState(width = minOf(1000, room.width - 40).dp, height = minOf(700, room.height - 40).dp, position = WindowPosition(Alignment.Center))
    fun quit() { desk.close(); exitApplication() }
    fun bringBack() { visible = true; place.isMinimized = false; wanted++ }
    LaunchedEffect(Unit) {
        desk.onWanted = ::bringBack
        while (true) {
            delay(300)
            if (show.delete()) bringBack()
            desk.checkInbox()
        }
    }
    val watching = desk.settings.rules.any { it.on }
    Tray(icon, tray, tooltip = if (watching) "Convex, watching ${many(desk.settings.rules.count { it.on }, "folder")}" else "Convex", onAction = ::bringBack) {
        Item("Open Convex", onClick = ::bringBack)
        Item("Quit", onClick = ::quit)
    }
    Window(
        onCloseRequest = {
            // It only stays when there's something to stay for.
            if (!watching && !desk.converting) return@Window quit()
            visible = false
            if (!desk.settings.saidItStays) {
                desk.change(desk.settings.copy(saidItStays = true))
                tray.sendNotification(Notification("Convex is still running", if (desk.converting) "It will finish what it's doing." else "It's watching your folders. Right-click the icon by the clock to quit."))
            }
        },
        state = place, visible = visible, title = "Convex", icon = icon,
        onPreviewKeyEvent = { e ->
            // Files copied in Explorer can be pasted.
            if (e.type == KeyEventType.KeyDown && e.isCtrlPressed && e.key == Key.V) {
                val copied = runCatching { filesIn(Toolkit.getDefaultToolkit().systemClipboard.getContents(null)) }.getOrDefault(emptyList())
                desk.add(copied)
                copied.isNotEmpty()
            } else false
        },
    ) {
        LaunchedEffect(Unit) {
            window.minimumSize = Dimension(820, 560)
            desk.onFinished = { done, failed ->
                if (!window.isActive) tray.sendNotification(Notification("Convex has finished", listOfNotNull("${many(done, "file")} ready".takeIf { done > 0 }, "${many(failed, "file")} didn't work".takeIf { failed > 0 }).joinToString(", ").ifEmpty { "Nothing was converted" }))
            }
        }
        LaunchedEffect(wanted) { if (wanted > 0) { window.toFront(); window.requestFocus() } }
        var over by remember { mutableStateOf(false) }
        val drop = remember {
            object : DragAndDropTarget {
                override fun onEntered(event: DragAndDropEvent) { over = true }
                override fun onExited(event: DragAndDropEvent) { over = false }
                override fun onEnded(event: DragAndDropEvent) { over = false }
                override fun onDrop(event: DragAndDropEvent): Boolean {
                    over = false
                    val files = runCatching { filesIn(event.awtTransferable) }.getOrDefault(emptyList())
                    desk.add(files)
                    return files.isNotEmpty()
                }
            }
        }
        val act = remember {
            Actions(
                files = { desk.add(FileDialog(window, "Choose files", FileDialog.LOAD).apply { isMultipleMode = true; isVisible = true }.files.toList()) },
                folder = { pickFolder(window, "Convert everything in this folder")?.let { desk.add(listOf(it)) } },
                pickFolder = { title, then -> pickFolder(window, title)?.let(then) },
                open = { f -> runCatching { Desktop.getDesktop().open(f) } },
                show = ::showInFolder,
                copy = { runCatching { Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(it), null) } },
            )
        }
        Box(Modifier.fillMaxSize().dragAndDropTarget({ e -> e.awtTransferable.isDataFlavorSupported(DataFlavor.javaFileListFlavor) }, drop)) {
            // Without a graphics chip to draw it, the light stands still.
            val chip = remember { runCatching { !window.renderApi.name.startsWith("SOFTWARE") }.getOrDefault(true) }
            Screen(desk, act, over, version, isSystemInDarkTheme(), moving = chip && visible && !place.isMinimized && (LocalWindowInfo.current.isWindowFocused || desk.converting))
        }
    }
}

private fun filesIn(t: Transferable?): List<File> =
    if (t?.isDataFlavorSupported(DataFlavor.javaFileListFlavor) != true) emptyList()
    else (t.getTransferData(DataFlavor.javaFileListFlavor) as List<*>).filterIsInstance<File>()

private fun pickFolder(window: Frame, title: String): File? = JFileChooser().run {
    fileSelectionMode = JFileChooser.DIRECTORIES_ONLY
    dialogTitle = title
    if (showDialog(window, "Choose this folder") == JFileChooser.APPROVE_OPTION) selectedFile else null
}

private fun showInFolder(f: File) {
    runCatching {
        // Explorer wants this exact shape, with the quotes only around the name.
        if (onWindows && f.exists()) Runtime.getRuntime().exec(arrayOf("explorer.exe", "/select,", f.absolutePath)) else Desktop.getDesktop().open(f.parentFile)
    }
}

internal fun picture(name: String) = Image.makeFromEncoded(Desk::class.java.getResourceAsStream("/$name")!!.readBytes())
