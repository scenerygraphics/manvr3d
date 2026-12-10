package graphics.scenery.manvr3d.ui

import graphics.scenery.manvr3d.Manvr3dMain
import graphics.scenery.manvr3d.vr.CellTrackingBase.ElephantMode
import graphics.scenery.manvr3d.vr.CellTrackingBase.PlaybackDirection
import graphics.scenery.ui.Button
import graphics.scenery.ui.ToggleButton
import graphics.scenery.ui.VRFloatingMenu
import graphics.scenery.utils.lazyLogger
import org.joml.Vector3f
import org.mastodon.collection.RefCollections
import kotlin.concurrent.thread
import kotlin.time.DurationUnit

class MenuBuilder(
    val manvr3d: Manvr3dMain,
    val menu: VRFloatingMenu
    ) {
    
    val logger by lazyLogger()

    val sciview = manvr3d.sciviewWin
    val vrBase = manvr3d.vrTracking
    val geometryHandler = manvr3d.geometryHandler
    val fileLogger = vrBase.fileLogger

    fun buildAll(): VRFloatingMenu {
        setupElephantMenu()
        setupGeneralMenu()
        setupTrackingMenu()

        return menu
    }

    private fun setupElephantMenu() {
        val unpressedColor = Vector3f(0.81f, 0.81f, 1f)
        val touchingColor = Vector3f(0.7f, 0.65f, 1f)
        val pressedColor = Vector3f(0.54f, 0.44f, 0.96f)
        val colName = "Elephant Menu"
        val delay = 500

        menu.addColumn(colName)
        menu.addButton(colName, "Stage all",
            command = { updateElephantActions(ElephantMode.StageSpots) }, depressDelay = delay,
            color = unpressedColor, touchingColor = touchingColor, pressedColor = pressedColor)
        menu.addButton(colName, "Train All TPs",
            command = { updateElephantActions(ElephantMode.TrainAll) }, depressDelay = delay,
            color = unpressedColor, touchingColor = touchingColor, pressedColor = pressedColor)
        menu.addButton(colName, "Predict All",
            command = { updateElephantActions(ElephantMode.PredictAll) }, depressDelay = delay,
            color = unpressedColor, touchingColor = touchingColor, pressedColor = pressedColor)
        menu.addButton(colName, "Predict TP",
            command = { updateElephantActions(ElephantMode.PredictTP) }, depressDelay = delay,
            color = unpressedColor, touchingColor = touchingColor, pressedColor = pressedColor)
        menu.addButton(colName, "Link All",
            command = { updateElephantActions(ElephantMode.NNLinking) }, depressDelay = delay,
            color = unpressedColor, touchingColor = touchingColor, pressedColor = pressedColor)

        logger.debug("Set up Elephant menu.")
    }

    var lastButtonTime = System.currentTimeMillis()

    /** Ensure that only a single Elephant action is triggered at a time */
    private fun updateElephantActions(mode: ElephantMode) {
        val buttonTime = System.currentTimeMillis()
        if ((buttonTime - lastButtonTime) > 1000) {
            thread {
                when (mode) {
                    ElephantMode.StageSpots -> manvr3d.stageSpots()
                    ElephantMode.TrainAll -> manvr3d.trainSpots()
                    ElephantMode.PredictTP -> manvr3d.predictSpots(false)
                    ElephantMode.PredictAll -> manvr3d.predictSpots(true)
                    ElephantMode.NNLinking -> manvr3d.linkSpots()
                }
                lastButtonTime = buttonTime
            }
        } else {
            sciview.camera?.showMessage("Have some patience!", duration = 1500, distance = 2f, size = 0.2f, centered = true)
        }
    }
    
    private fun setupGeneralMenu() {
        val cam = sciview.camera ?: throw IllegalStateException("Could not find camera")

        val color = Vector3f(0.8f)
        val pressedColor = Vector3f(0.95f, 0.35f, 0.25f)
        val touchingColor = Vector3f(0.7f, 0.55f, 0.55f)

        val undoButton = Button(
            "Undo",
            command = { manvr3d.undoRedo() }, byTouch = false, depressDelay = 250, grabable = false,
            defaultColor = color, pressedColor = pressedColor, touchingColor = touchingColor, textInFront = true
        )
        val redoButton = Button(
            "Redo",
            command = { manvr3d.undoRedo(redo = true) }, byTouch = false, depressDelay = 250, grabable = false,
            defaultColor = color, pressedColor = pressedColor, touchingColor = touchingColor, textInFront = true
        )
        val resetViewButton = Button(
            "Recenter", command = {
                manvr3d.resetView()
            }, byTouch = false, depressDelay = 250, grabable = false,
            defaultColor = color, pressedColor = pressedColor, touchingColor = touchingColor, textInFront = true
        )

        val togglePlaybackDirBtn = ToggleButton(
            textFalse = "BW", textTrue = "FW", command = {
                vrBase.playDirection = if (vrBase.playDirection == PlaybackDirection.Forward) {
                    PlaybackDirection.Backward
                } else {
                    PlaybackDirection.Forward
                }
                manvr3d.sciviewWin.camera?.showMessage(
                    "Play & Track ${if (vrBase.playDirection == PlaybackDirection.Forward) "forward" else "backward"}",
                    distance = 1.2f, size = 0.2f, centered = true
                )
            }, byTouch = false, defaultColor = Vector3f(0.52f, 0.87f, 0.86f), default = false, grabable = false,
            touchingColor = color, pressedColor = Vector3f(0.84f, 0.87f, 0.52f), textInFront = true
        )
        val playSlowerBtn = Button(
            "<", command = {
                vrBase.volumesPerSecond = maxOf(vrBase.volumesPerSecond - 1f, 1f)
                cam.showMessage(
                    "Speed: ${"%.0f".format(vrBase.volumesPerSecond)} vol/s",
                    distance = 1.2f, size = 0.2f, centered = true
                )
            }, byTouch = false, depressDelay = 250, defaultColor = color,
            pressedColor = pressedColor, touchingColor = touchingColor, textInFront = true, grabable = false,
        )
        val playFasterBtn = Button(
            ">", command = {
                vrBase.volumesPerSecond = minOf(vrBase.volumesPerSecond + 1f, 20f)
                cam.showMessage(
                    "Speed: ${"%.0f".format(vrBase.volumesPerSecond)} vol/s",
                    distance = 1.2f, size = 0.2f, centered = true
                )
            }, byTouch = false, depressDelay = 250, defaultColor = color, grabable = false,
            pressedColor = pressedColor, touchingColor = touchingColor, textInFront = true
        )
        val goToLastBtn = Button(
            ">|", command = {
                vrBase.playing = false
                manvr3d.volumeNode.goToLastTimepoint()
                vrBase.notifyObservers(manvr3d.volumeNode.currentTimepoint)
                cam.showMessage("Jumped to timepoint ${manvr3d.volumeNode.currentTimepoint}.",
                    distance = 1.2f, size = 0.2f, centered = true)
            }, byTouch = false, depressDelay = 250, defaultColor = color, grabable = false,
            pressedColor = pressedColor, touchingColor = touchingColor, textInFront = true
        )
        val goToFirstBtn = Button(
            "|<", command = {
                vrBase.playing = false
                manvr3d.volumeNode.goToFirstTimepoint()
                vrBase.notifyObservers(manvr3d.volumeNode.currentTimepoint)
                cam.showMessage("Jumped to timepoint ${manvr3d.volumeNode.currentTimepoint}.",
                    distance = 1.2f, size = 0.2f, centered = true)
            }, byTouch = false, depressDelay = 250, defaultColor = color, grabable = false,
            pressedColor = pressedColor, touchingColor = touchingColor, textInFront = true
        )


        menu.addColumn("General Menu")
        menu.addRow("General Menu",
            goToFirstBtn, playSlowerBtn, togglePlaybackDirBtn, playFasterBtn, goToLastBtn)
        menu.addRow(
            "General Menu", undoButton, redoButton, resetViewButton)


        menu.addColumn("Toggle Menu")

        val decTransparencyBtn = Button(
            " - ", command = {
                manvr3d.shiftVolumeTransparency(delta = -0.1f)
            }, byTouch = false, depressDelay = 250, grabable = false,
            defaultColor = color, pressedColor = pressedColor, touchingColor = touchingColor, textInFront = true
        )

        val incTransparencyBtn = Button(
            " + ", command = {
                manvr3d.shiftVolumeTransparency(delta = 0.1f)
            }, byTouch = false, depressDelay = 250, grabable = false,
            defaultColor = color, pressedColor = pressedColor, touchingColor = touchingColor, textInFront = true
        )

        val volumeToggleBtn = ToggleButton(
            "Volume off", "Volume on", command = { state ->
                manvr3d.setVolumeOnlyVisibility(state)
            }, byTouch = false, defaultColor = color, pressedColor = pressedColor, grabable = false,
            touchingColor = touchingColor, default = manvr3d.volumeNode.visible, textInFront = true)

        menu.addRow("Toggle Menu", volumeToggleBtn, decTransparencyBtn, incTransparencyBtn)

        val autoContrastBtn = Button(
            "Auto Contrast", command = {
                manvr3d.toggleAutoIntensity()
            }, byTouch = false, defaultColor = color, pressedColor = pressedColor, touchingColor = touchingColor,
            grabable = false, textInFront = true)

        val lowerBoundUpBtn = Button(
            " L+ ", command =  {
                manvr3d.intensity.rangeMin /= 0.8f
                manvr3d.updateUI()
            }, byTouch = false, depressDelay = 250, grabable = false,
            defaultColor = color, pressedColor = pressedColor, touchingColor = touchingColor, textInFront = true
        )

        val lowerBoundDownBtn = Button(
            " L- ", command =  {
                manvr3d.intensity.rangeMin *= 0.8f
                manvr3d.updateUI()
            }, byTouch = false, depressDelay = 250, grabable = false,
            defaultColor = color, pressedColor = pressedColor, touchingColor = touchingColor, textInFront = true
        )

        val upperBoundUpBtn = Button(
            " H+ ", command =  {
                manvr3d.intensity.rangeMax /= 0.8f
                manvr3d.updateUI()
            }, byTouch = false, depressDelay = 250, grabable = false,
            defaultColor = color, pressedColor = pressedColor, touchingColor = touchingColor, textInFront = true
        )

        val upperBoundDownBtn = Button(
            " H- ", command =  {
                manvr3d.intensity.rangeMax *= 0.8f
                manvr3d.updateUI()
            }, byTouch = false, depressDelay = 250, grabable = false,
            defaultColor = color, pressedColor = pressedColor, touchingColor = touchingColor, textInFront = true
        )

        menu.addRow("Toggle Menu", autoContrastBtn,
            lowerBoundDownBtn, lowerBoundUpBtn, upperBoundDownBtn, upperBoundUpBtn)

        val lensToggleButton = ToggleButton(
            "Lens off", "Lens on", command = { state ->
                vrBase.isLensingActive = state
                // We accumulate lensing time per session for statistics
                if (vrBase.isLensingActive) {
                    fileLogger.beginLensing()
                } else {
                    fileLogger.endLensing()
                }
            }, byTouch = false, defaultColor = color, pressedColor = pressedColor, grabable = false,
            touchingColor = touchingColor, default = vrBase.isLensingActive, textInFront = true)

        val lensRadiusDownBtn = Button(
            " R- ", command = {
                vrBase.changeLensingRadius(0.8f)
            }, byTouch = false, depressDelay = 250, grabable = false,
            defaultColor = color, pressedColor = pressedColor, touchingColor = touchingColor, textInFront = true
        )

        val lensRadiusUpBtn = Button(
            " R+ ", command = {
                vrBase.changeLensingRadius(1.2f)
            }, byTouch = false, depressDelay = 250, grabable = false,
            defaultColor = color, pressedColor = pressedColor, touchingColor = touchingColor, textInFront = true
        )

        val lensBackgroundButton = ToggleButton("Context Off", "Context On", command = {
            val backgroundState = manvr3d.volumeNode.lensingBackgroundStrength > 0.001
            manvr3d.volumeNode.lensingBackgroundStrength = if (backgroundState) 0.0f else 0.04f
        }, byTouch = false, defaultColor = color,pressedColor = pressedColor, grabable = false,
            touchingColor = touchingColor, default = true, textInFront = true)

        menu.addRow("Toggle Menu",
            lensToggleButton, lensRadiusDownBtn, lensRadiusUpBtn, lensBackgroundButton)

        val spotRadiusUpBtn = Button(
            " + ", command = {
                manvr3d.geometryHandler.increaseSphereInstanceScale()
                manvr3d.updateUI()
            }, byTouch = false, depressDelay = 250, grabable = false,
            defaultColor = color, pressedColor = pressedColor, touchingColor = touchingColor, textInFront = true
        )

        val spotRadiusDownBtn = Button(
            " - ", command = {
                manvr3d.geometryHandler.decreaseSphereInstanceScale()
                manvr3d.updateUI()
            }, byTouch = false, depressDelay = 250, grabable = false,
            defaultColor = color, pressedColor = pressedColor, touchingColor = touchingColor, textInFront = true
        )

        val toggleSpotVisBtn = ToggleButton(
            "Spots off", "Spots on",
            command = { state ->
                manvr3d.isSpotVisible = state
                geometryHandler.setSpotVisibility(manvr3d.isSpotVisible)
            }, byTouch = false, defaultColor = color, pressedColor = pressedColor, grabable = false,
            touchingColor = touchingColor, default = manvr3d.isSpotVisible, textInFront = true
        )

        val resetSpotRadiusBtn = Button(
            "Reset Size", command = {
                manvr3d.geometryHandler.resetSphereInstanceScale()
                manvr3d.updateUI()
            }, byTouch = false, depressDelay = 250, grabable = false,
            defaultColor = color, pressedColor = pressedColor, touchingColor = touchingColor, textInFront = true
        )

        menu.addRow("Toggle Menu", toggleSpotVisBtn, spotRadiusDownBtn, spotRadiusUpBtn, resetSpotRadiusBtn)

        val trackRadiusUpBtn = Button(
            " + ", command = {
                manvr3d.geometryHandler.increaseLinkScale()
                manvr3d.updateUI()
            }, byTouch = false, depressDelay = 250, grabable = false,
            defaultColor = color, pressedColor = pressedColor, touchingColor = touchingColor, textInFront = true
        )

        val trackRadiusDownBtn = Button(
            " - ", command = {
                manvr3d.geometryHandler.decreaseLinkScale()
                manvr3d.updateUI()
            }, byTouch = false, depressDelay = 250, grabable = false,
            defaultColor = color, pressedColor = pressedColor, touchingColor = touchingColor, textInFront = true
        )

        val toggleTrackVisBtn = ToggleButton(
            "Tracks off", "Tracks on",
            command = { state ->
                manvr3d.isTrackVisible = state
                geometryHandler.setTrackVisibility(manvr3d.isTrackVisible)
            }, byTouch = false, defaultColor = color, pressedColor = pressedColor,
            touchingColor = touchingColor, default = true, textInFront = true, grabable = false
        )

        val shortTracksToggleBtn = ToggleButton(
            "Full Tracks", "Short Tracks", command = { state ->
                manvr3d.geometryHandler.showShortTrackWindow = state
                manvr3d.geometryHandler.updateSegmentVisibility()
            }, defaultColor = color, pressedColor = pressedColor, grabable = false,
            touchingColor = touchingColor, default = false, textInFront = true
        )

        menu.addRow("Toggle Menu",
            toggleTrackVisBtn, trackRadiusDownBtn, trackRadiusUpBtn, shortTracksToggleBtn)

        menu.addToggleButton("Toggle Menu", "Preview Off", "Preview On",
            command = { state ->
                vrBase.enableTrackingPreview = state
                geometryHandler.toggleLinkPreviews(vrBase.enableTrackingPreview)
            }, color = color, pressedColor = pressedColor, touchingColor = touchingColor, defaultState = vrBase.enableTrackingPreview)


        menu.addColumn("Cleanup Menu")
        menu.addButton("Cleanup Menu", "Merge overlaps", command = {
            manvr3d.mergeOverlapsAndUpdate(manvr3d.volumeNode.currentTimepoint)
        }, color = color, pressedColor = pressedColor, touchingColor = touchingColor)
        menu.addButton("Cleanup Menu", "Merge selected", command = {
            manvr3d.mergeSelectionAndUpdate()
        }, color = color, pressedColor = pressedColor, touchingColor = touchingColor)
        menu.addButton("Cleanup Menu", "Delete Graph", command = {
            manvr3d.deleteGraphAndUpdate()
        }, byTouch = false, color = color, pressedColor = pressedColor, touchingColor = touchingColor)
        menu.addButton("Cleanup Menu", "Delete TP", command = {
            manvr3d.deleteTimepointAndUpdate(manvr3d.volumeNode.currentTimepoint)
        }, byTouch = false, color = color, pressedColor = pressedColor, touchingColor = touchingColor)

        logger.debug("Set up general menus.")
    }

    private fun setupTrackingMenu() {
        menu.addColumn("Tracking Menu")

        val trackAllButton = Button(" |<->| ", command = {
            thread {
                val selected = manvr3d.mastodon.selectionModel.selectedVertices
                val fwdTime = manvr3d.semiAutoTracker.track(true)
                manvr3d.mastodon.selectionModel.clearSelection()
                selected.forEach {
                    manvr3d.mastodon.selectionModel.setSelected(it, true)
                }
                val bwdTime = manvr3d.semiAutoTracker.track(false)
                val totalTime = fwdTime.plus(bwdTime)
                val logText = "Tracked ${selected.size} cell${if (selected.size == 1) "" else "s"} " +
                        "forward and backward in ${totalTime.toString(DurationUnit.SECONDS, 2)}."
                logger.info(logText)
                fileLogger.append(logText)
                manvr3d.recordVREditEvent("Semi-auto Track Full", totalTime)
                manvr3d.geometryHandler.clearSpotSelection()
                manvr3d.geometryHandler.clearLinkSelection()
            }
        }, depressDelay = 250, textInFront = true, grabable = false)

        val trackFwdButton = Button(" |-> ", command = {
            thread {
                val selected = manvr3d.mastodon.selectionModel.selectedVertices
                val fwdTime = manvr3d.semiAutoTracker.track(true)
                val logText = "Tracked ${selected.size} cell${if (selected.size == 1) "" else "s"} forward " +
                        "in ${fwdTime.toString(DurationUnit.SECONDS, 2)}."
                logger.info(logText)
                fileLogger.append(logText)
                manvr3d.recordVREditEvent("Semi-auto Track Forward", fwdTime)
                manvr3d.geometryHandler.clearSpotSelection()
                manvr3d.geometryHandler.clearLinkSelection()
            }
        }, depressDelay = 250, textInFront = true, grabable = false)

        val trackBwdButton = Button(" <-| ", command = {
            thread {
                val selected = manvr3d.mastodon.selectionModel.selectedVertices
                val bwdTime = manvr3d.semiAutoTracker.track(false)
                val logText = "Tracked ${selected.size} cell${if (selected.size == 1) "" else "s"} backward " +
                        "in ${bwdTime.toString(DurationUnit.SECONDS, 2)}."
                logger.info(logText)
                fileLogger.append(logText)
                manvr3d.recordVREditEvent("Semi-auto Track Backward", bwdTime)
                manvr3d.geometryHandler.clearSpotSelection()
                manvr3d.geometryHandler.clearLinkSelection()
            }
        }, depressDelay = 250, textInFront = true, grabable = false)

        menu.addRow("Tracking Menu", trackAllButton, trackBwdButton, trackFwdButton)

        val attachLensToCellBtn = Button("Lens to cell", command = {
            // If this returns a boolean, it indicates whether (controller) lensing was previously active
            // so we can restore the state later
            vrBase.attachLensToCell()
        }, depressDelay = 250, textInFront = true, grabable = false)

        val resetLensBtn = Button("Reset lens", command = {
            vrBase.wantLensAtCell = false
            vrBase.isLensingActive = false
        }, depressDelay = 250, textInFront = true, grabable = false)

        menu.addRow("Tracking Menu", attachLensToCellBtn, resetLensBtn)

        val selectBranchBtn = Button("Select Branch", command = {
            geometryHandler.selectBranchFromSelection()
        }, depressDelay = 250, textInFront = true, grabable = false)

        val markVerifiedBtn = Button("Mark Completed", command = {
            geometryHandler.markSelectionVerified()
        }, depressDelay = 250, textInFront = true, grabable = false)

        menu.addRow("Tracking Menu", selectBranchBtn, markVerifiedBtn)

        val hideUnselectedBtn = Button("Hide Unselected", command = {
            geometryHandler.hideUnselected()
        }, depressDelay = 250, textInFront = true, grabable = false)

        val resetVisibilityBtn = Button("Reset Visibility", command = {
            geometryHandler.resetVisibility()
        }, depressDelay = 250, textInFront = true, grabable = false)

        menu.addRow("Tracking Menu", hideUnselectedBtn, resetVisibilityBtn)

        val deleteUpwardBtn = Button("<-X Del", command = {
            geometryHandler.deleteDirectionalAndUpdate(false)
        }, depressDelay = 250, textInFront = true, grabable = false)

        val deleteDownwardBtn = Button("Del X->", command = {
            geometryHandler.deleteDirectionalAndUpdate(true)
        }, depressDelay = 250, textInFront = true, grabable = false)

        menu.addRow("Tracking Menu", deleteUpwardBtn, deleteDownwardBtn)


        val uncertaintyToggleBtn = ToggleButton("Show Uncertainty", "Show Uncertainty",
            command = { state ->
                manvr3d.toggleUncertaintyColoring(state)
                manvr3d.updateUI()
            }, default = manvr3d.showUncertainty, textInFront = true, grabable = false)

        val graphToggleBtn = ToggleButton("Show Graph", "Hide Graph", command = { state ->
            vrBase.graphViewer.visible = state
        }, default = false, textInFront = true, grabable = false)

        menu.addRow("Tracking Menu", uncertaintyToggleBtn, graphToggleBtn)
    }
}