package minui

// The screen stack: Heroes-shaped navigation - push a screen, back out pops. A layer holds a
// `&Frame` **box**: a push shares the screen instead of copying it. Rules (testable headless,
// `stress/minui-xml`): never empty, paint from the last opaque layer, input to the top layer only.

// One layer of the stack.
data class Layer(var frame: &Frame, var name: Str, var opaque: Bool)

// The stack itself: a list with a first layer, always.
data class ScreenStack(var layers: List<Layer>)

// A stack with its first (bottom) screen in it. Nothing else can create one, so no stack is empty.
fun newStack(first: &Frame, name: Str, opaque: Bool): ScreenStack {
    return ScreenStack(listOf<Layer>(Layer(first, name, opaque)))
}

fun stackPush(stack: *ScreenStack, frame: &Frame, name: Str, opaque: Bool): Unit {
    stack.layers.append(Layer(frame, name, opaque))
}

// Drop the top layer; refuses (answers false) when only the first layer is left - the bottom
// screen has nowhere to back out to, and minui does not decide when a window closes.
fun stackPop(stack: *ScreenStack): Bool {
    if (stack.layers.size() <= 1) {
        return false
    }
    stack.layers.removeAt(stack.layers.size() - 1)
    return true
}

fun stackSize(stack: *ScreenStack): Int {
    return stack.layers.size()
}

// The top layer's name - what the app switches on ("menu", "game") where the interface would
// otherwise dispatch on a type. The bottom layer's name when only it is left.
fun stackTopName(stack: *ScreenStack): Str {
    return stack.layers[stack.layers.size() - 1].name
}

// The top layer's frame, as the raw pointer every tree function takes. It stays valid while the box
// is in the stack: `stackPop` is what invalidates it, and only for the layer it removes.
fun stackTop(stack: *ScreenStack): *Frame {
    val box: &Frame = stack.layers[stack.layers.size()-1].frame
    return * box
}

// The lowest layer that still needs painting: the last opaque one. A stack of one answers 0.
fun stackPaintBase(stack: *ScreenStack): Int {
    var base: Int = 0
    var level: Int = 0
    while (level < stack.layers.size()) {
        if (stack.layers[level].opaque) {
            base = level
        }
        level++
    }
    return base
}

// Paint the stack bottom-up from the last opaque layer. `custom` gets the screen's *name* as well
// as the node: custom painting is the app's own code, which switches on the name (no vtable).
fun stackPaint(stack: *ScreenStack, theme: *UiTheme, ui: *Ui, custom: (Str, Int) -> Unit): Unit {
    val base: Int = stackPaintBase(stack)
    var level: Int = base
    while (level < stack.layers.size()) {
        val layer: Layer = stack.layers[level]
        val name: Str = layer.name
        val box: &Frame = layer.frame
        val perNode: (Int) -> Unit = (node: Int) -> {
            custom(name, node)
        }
        paintFrame(*box, *theme, ui, perNode)
        level++
    }
}

// One event, to the top layer only.
fun stackEvent(stack: *ScreenStack, e: *UiEvent, answer: (Hit, *UiEvent) -> Bool): Hit {
    val f: *Frame = stackTop(stack)
    return uiEvent(f, e, answer)
}

// The window follows the top screen: a push or a pop is usually a different window size. The size
// is the frame's root rect, which is where `newFrame`'s width and height went.
fun stackResizeTop(stack: *ScreenStack, ui: *Ui): Bool {
    val f: *Frame = stackTop(stack)
    val r: Rect = f.nodes[f.root].rect
    return uiResize(ui, smSize(r.width, r.height))
}
