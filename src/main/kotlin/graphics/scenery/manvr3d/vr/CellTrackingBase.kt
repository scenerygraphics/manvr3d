package graphics.scenery.manvr3d.vr

import graphics.scenery.manvr3d.Manvr3dMain
import graphics.scenery.*
import graphics.scenery.attribute.material.Material
import graphics.scenery.controls.*
import graphics.scenery.controls.behaviours.AnalogInputWrapper
import graphics.scenery.controls.behaviours.VRTouch
import graphics.scenery.primitives.TextBoard
import graphics.scenery.ui.*
import graphics.scenery.utils.MaybeIntersects
import graphics.scenery.utils.SystemHelpers
import graphics.scenery.utils.extensions.*
import graphics.scenery.utils.lazyLogger
import graphics.scenery.volumes.RAIVolume
import graphics.scenery.volumes.Volume
import org.mastodon.mamut.model.Spot
import org.scijava.ui.behaviour.ClickBehaviour
import sc.iview.SciView
import graphics.scenery.manvr3d.analysis.HedgehogAnalysis.SpineGraphVertex
import graphics.scenery.controls.behaviours.MultiButtonManager
import graphics.scenery.controls.behaviours.ThumbstickMovement
import graphics.scenery.controls.behaviours.VRGrab
import graphics.scenery.controls.behaviours.VRTwoHandNodeTransform
import graphics.scenery.controls.behaviours.VRGrabTheWorld
import graphics.scenery.controls.behaviours.VRPress
import graphics.scenery.manvr3d.behaviours.AddDeleteResetBehavior
import graphics.scenery.manvr3d.behaviours.ControllerTrackBehaviour
import graphics.scenery.manvr3d.behaviours.CycleMenuAndLockAxisBehaviour
import graphics.scenery.manvr3d.behaviours.DragSelectBehavior
import graphics.scenery.manvr3d.behaviours.MoveSpotVRBehaviour
import graphics.scenery.manvr3d.behaviours.ScaleCursorOrSpotsBehaviour
import graphics.scenery.manvr3d.behaviours.TimepointScrollBehaviour
import graphics.scenery.manvr3d.ui.MenuBuilder
import graphics.scenery.manvr3d.util.GeometryHandler
import graphics.scenery.utils.TimepointObservable
import graphics.scenery.manvr3d.util.SpineMetadata
import graphics.scenery.manvr3d.util.CellTrackingButtonMapper
import graphics.scenery.manvr3d.ui.GraphViewer
import org.joml.Quaternionf
import org.joml.Vector3f
import org.joml.Vector4f
import java.io.BufferedWriter
import java.io.FileWriter
import java.lang.Math
import java.nio.file.Path
import java.util.ArrayList
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlin.math.sqrt

/**
 * Base class for different VR cell tracking purposes. It includes functionality to add spines and edgehogs,
 * as used by [EyeTracking], and registers controller bindings via [inputSetup].
 * @param sciview The [SciView] instance to use
 * @param manvr3d An instance of [Manvr3dMain], used for interactions with the Mastodon data structure
 * @param geometryHandler The [GeometryHandler] that handles spheres (cells) and cylinders (track segments)
 * @param resolutionScale Allows rendering the VR window at higher or lower resolution than natively supported
 */
open class CellTrackingBase(
    open var sciview: SciView,
    open var manvr3d: Manvr3dMain,
    open var geometryHandler: GeometryHandler,
    val updateQueue: LinkedBlockingQueue<() -> Unit>,
    val resolutionScale: Float = 1f
): TimepointObservable() {
    val logger by lazyLogger()

    lateinit var sessionId: String
    lateinit var sessionDirectory: Path

    lateinit var hmd: OpenXRHMD

    val hedgehogs = Mesh()
    val hedgehogIds = AtomicInteger(0)
    lateinit var volume: Volume

    val referenceTarget = Icosphere(0.004f, 2)

    @Volatile var eyeTrackingActive = false
    var playing = false
    var playDirection = PlaybackDirection.Backward
    var volumesPerSecond = 6f
    var skipToNext = false
    var skipToPrevious = false

    private lateinit var lightTetrahedron: List<PointLight>

    val volumeTimepointWidget = TextBoard(inFront = true)

    enum class HedgehogVisibility { Hidden, PerTimePoint, Visible }

    enum class PlaybackDirection { Forward, Backward }

    enum class ElephantMode { StageSpots, TrainAll, PredictTP, PredictAll, NNLinking }

    var hedgehogVisibility = HedgehogVisibility.Hidden


    var leftVRController: TrackedDevice? = null
    var rightVRController: TrackedDevice? = null

    val cursor = CursorTool()
    val cursorSelectColor = Vector3f(1f, 0.25f, 0.25f)
    val cursorTrackingColor = Vector3f(0.65f, 1f, 0.22f)

    val controllerColor = Vector3f(0.12f)

    lateinit var leftVRMenu: VRFloatingMenu

    lateinit var graphViewer: GraphViewer

    var enableTrackingPreview = true

    val grabButtonManager = MultiButtonManager()
    val resetRotationBtnManager = MultiButtonManager()
    lateinit var thumbstickMovement: ThumbstickMovement

    val buttonMapper = CellTrackingButtonMapper

    val fileLogger = manvr3d.fileLogger

    var lensPosition = Vector3f(0f)
    var wantLensAtCell = false
    /** Maps a timepoint to a spot index for retrieval during [updateLensAtCellPosition]. */
    val selectedTrackForLens = mutableMapOf<Int, Int>()

    open fun run() {
        sciview.toggleVRRendering(resolutionScale = resolutionScale)
        hmd = sciview.hub.getWorkingHMD() as? OpenXRHMD ?: throw IllegalStateException("Could not find headset")

        if (!hmd.awaitInteractionProfile()) {
            logger.warn("Headset did not report a controller profile in time (session not focused?)")
            return
        }

        // Load profile for this headset
        if (!buttonMapper.loadProfileForHMD(hmd)) {
            logger.warn("Failed to load controller profile")
            return
        }

        val shell = Box(Vector3f(20.0f, 20.0f, 20.0f), insideNormals = true)
        shell.ifMaterial {
            cullingMode = Material.CullingMode.Front
            diffuse = Vector3f(0.4f, 0.4f, 0.4f)
        }

        shell.spatial().position = Vector3f(0.0f, 0.0f, 0.0f)
        shell.name = "Shell"
        sciview.addNode(shell)

        lightTetrahedron = Light.createLightTetrahedron<PointLight>(
            Vector3f(0.0f, 0.0f, 0.0f),
            spread = 5.0f,
            radius = 15.0f,
            intensity = 5.0f
        )
        lightTetrahedron.forEach { sciview.addNode(it) }

        val volumeNodes = sciview.findNodes { node -> Volume::class.java.isAssignableFrom(node.javaClass) }

        val v = (volumeNodes.firstOrNull() as? Volume)
        if(v == null) {
            logger.warn("No volume found, bailing")
            return
        } else {
            logger.info("found ${volumeNodes.size} volume nodes. Using the first one: ${volumeNodes.first()}")
            volume = v
        }

        logger.info("Adding onDeviceConnect handlers")
        hmd.onDeviceConnect { trackerInput, device, timestamp ->
            logger.info("onDeviceConnect called, cam=${sciview.camera}")
            if (device.type == TrackedDeviceType.Controller) {
                logger.info("Got device ${device.name} at $timestamp")
                device.model?.let {
                    trackerInput.attachToNode(device, it, sciview.camera)
                    val meshPrimitives = mutableListOf<Mesh>()
                    fun collectMeshChildren(node: Node) {
                        if (node is Mesh) {
                            meshPrimitives.add(node)
                        }
                        node.children.forEach { n ->
                            collectMeshChildren(n)
                        }
                    }
                    collectMeshChildren(it)
                    meshPrimitives.forEach { mesh ->
                        mesh.ifMaterial { diffuse = controllerColor }
                    }
                }
                when (device.role) {
                    TrackerRole.Invalid -> {}
                    TrackerRole.LeftHand -> {
                        leftVRController = device
                        device.model?.let {
                            it.name = "leftHand"
                            leftVRMenu = VRFloatingMenu(
                                columnScale = 0.03f,
                                spawnPosition = {
                                    (it.boundingBox?.worldCenter ?: Vector3f()) + Vector3f(0f, 0.1f, 0f)
                                },
                                scene = sciview.currentScene, hmd = hmd, cursor = cursor, camera = sciview.camera!!
                            )
                            val menuBuilder = MenuBuilder(manvr3d, leftVRMenu)
                            menuBuilder.buildAll()

                            graphViewer = GraphViewer(sciview, manvr3d.mastodon, hmd,
                                cursor, sciview.camera, updateQueue, manvr3d,
                                {
                                    (it.boundingBox?.worldCenter ?: Vector3f()) + Vector3f(0.15f, 0.1f, -0.2f)
                                },
                                {cursor.getPosition()},
                                {cursor.showPointer},
                                { tp ->
                                    manvr3d.goToTimepoint(tp)
                                })

                            onLeftHandReady()
                            leftVRMenu.hideAll()
                            buttonMapper.mapper.attachUIForRole(device.role, it, textScale = 0.018f)
                            logger.info("Finished setting up left controller button layout")
                        }
                    }
                    TrackerRole.RightHand -> {
                        rightVRController = device
                        attachCursorAndTimepointWidget()
                        device.model?.let {
                            it.name = "rightHand"
                            buttonMapper.mapper.attachUIForRole(device.role, it, textScale = 0.02f)
                            logger.info("Finished setting up right controller button layout")
                        }
                    }
                }
                Unit
            }
        }
        inputSetup()

        manvr3d.rebuildGeometry()
        launchUpdaterThread()
        launchLensingThread()
        launchMenuPointerIntersectionThread()
    }

    /** Callback that can be used in [EyeTracking] to perform additional logic once the controllers were found. */
    protected open fun onLeftHandReady() {}

    var controllerTrackingActive = false

    /** This class combines information from tracked points during tracking. Supports storing spots if the user
     * wants to connect existing spots instead of creating new ones. */
    data class TrackedPoint( val pos: Vector3f, val tp: Int, val radius: Float, val spot: Spot? = null )

    /** Intermediate storage for a single track created with the controllers.
     * Once tracking is finished, this track is sent to Mastodon. Each point contains the position, timepoint and radius,
     * and possibly existing spots that were selected. */
    val trackPointList = mutableListOf<TrackedPoint>()

    /** Stops the current controller tracking process and sends the created track to Mastodon. */
    fun endControllerTracking() {
        if (!controllerTrackingActive) return

        logger.info("Ending controller tracking now and sending ${trackPointList.size} spots to Mastodon to chew on.")
        controllerTrackingActive = false
        geometryHandler.addTrackToMastodon(trackPointList)
        cursor.resetColor()

        buttonMapper.let {
            it.mapper.updateLabel(it.ADD_DELETE_RESET, "Add", it.defaultColor)
        }

        fileLogger.endControllerTracking(trackPointList)
    }

    var isLensingActive = false
        set(value) {
            manvr3d.volumeNode.slicingMode = if (value) Volume.SlicingMode.LensingSmooth else Volume.SlicingMode.None
            manvr3d.geometryHandler.sphere.enableLens = value
            manvr3d.geometryHandler.cylinder.enableLens = value
            field = value
        }

    private fun updateLensAtCellPosition() {
        if (!wantLensAtCell) return
        val graph = manvr3d.mastodon.model.graph
        graph.lock.readLock().lock()
        try {
            val posArray = FloatArray(3)
            val ref = graph.vertexRef()
            selectedTrackForLens[manvr3d.currentTimepoint]?.let { id ->
                graph.graphIdBimap.getVertex(id, ref)
                ref.localize(posArray)
                val pos = manvr3d.mastodonToSciviewCoords(posArray)
                lensPosition = pos
            }
        } finally {
            graph.lock.readLock().unlock()
        }
    }

    /** Attach a volume lens to the first selected cell in the current timepoint. This selects the whole connected
     * branch and follows it with the lens.
     * Returns a boolean that indicates whether (controller) lensing was previously active or not.*/
    fun attachLensToCell() {
        // Grab the first selected spot in the current timepoint
        val selected =
            manvr3d.mastodon.selectionModel.selectedVertices.firstOrNull { it.timepoint == manvr3d.currentTimepoint }
                ?: return
        selectedTrackForLens.clear()
        // Get a single track through the selected spot, including all ancestors and the sub-branches of the first child
        for (spot in manvr3d.geometryHandler.gatherSinglePath(selected)) {
            selectedTrackForLens[spot.timepoint] = spot.internalPoolIndex
        }
        wantLensAtCell = true
        isLensingActive = true
        updateLensAtCellPosition()
    }

    fun changeLensingRadius(factor: Float) {
        val oldRadius = manvr3d.volumeNode.lensingRadius
        val newRadius = oldRadius * factor
        manvr3d.geometryHandler.updateGeometryLensRadius(newRadius)
        manvr3d.volumeNode.lensingRadius = newRadius
    }

    fun launchLensingThread() {
        thread {
            logger.debug("Launched lensing thread")
            while (sciview.running && manvr3d.isVRactive) {
                if (isLensingActive) {
                    val pos = if (wantLensAtCell) lensPosition else cursor.getPosition()
                    manvr3d.geometryHandler.updateLensPosition(pos)
                    Thread.sleep(20)
                } else {
                    Thread.sleep(200)
                }
            }
        }
    }

    /** Attach a spherical cursor to the right controller. */
    private fun attachCursorAndTimepointWidget(debug: Boolean = false) {
        // Only attach if not already attached
        if (sciview.findNodes { it.name == "VR Cursor" }.isNotEmpty()) {
            return
        }

        volumeTimepointWidget.text = volume.currentTimepoint.toString()
        volumeTimepointWidget.name = "Volume Timepoint Widget"
        volumeTimepointWidget.fontColor = Vector4f(0.4f, 0.45f, 1f, 1f)
        volumeTimepointWidget.spatial {
            scale = Vector3f(0.06f)
            position = Vector3f(-.035f, -.03f, .02f)
            rotation = Quaternionf().rotationXYZ(-1.2f, .1f, 0f)
        }

        rightVRController?.model?.let {
            cursor.attachCursorAndPointer(it, debug)
            sciview.addNode(volumeTimepointWidget, activePublish = false, parent = it)
            logger.debug("Attached cursor and timepoint widget to right controller.")
        }
    }

    open fun inputSetup()
    {
        logger.debug("Starting to set up VR controller bindings")
        val cam = sciview.camera ?: throw IllegalStateException("Could not find camera")

        val mapper = buttonMapper.mapper

        thumbstickMovement = ThumbstickMovement.createAndSet(
            hmd, TrackerRole.LeftHand, cam, 1.5f, 1.5f,
            // The grip offset is rotated because many controllers have their joystick plane
            // rotated against their model coordinate system
            Quaternionf().rotateX(Math.toRadians(-45.0).toFloat()),
            { delta ->
                leftVRMenu.grabber.nudgeHandlePosition(delta)
                graphViewer.grabber.nudgeHandlePosition(delta)
            }
        )

        val scaleCursorOrSpotsUp = AnalogInputWrapper(ScaleCursorOrSpotsBehaviour(manvr3d, 1.02f), sciview.currentScene)
        val scaleCursorOrSpotsDown = AnalogInputWrapper(ScaleCursorOrSpotsBehaviour(manvr3d, 0.98f), sciview.currentScene)

        val toggleMenu = ClickBehaviour { _, _ ->
            leftVRMenu.toggleVisibility()
            // Revert back to normal cursor when the menu is toggled off
            if (!leftVRMenu.isMenuVisible) {
                cursor.switchSphereAndPointer(false)
            }
        }

        val cycleMenuPrevious = ClickBehaviour { _, _ ->
            leftVRMenu.cyclePrevious()
        }

        mapper.bind(hmd, buttonMapper.STEP_FWD, AnalogInputWrapper(
            TimepointScrollBehaviour(this, PlaybackDirection.Forward), sciview.currentScene))
        mapper.bind(hmd, buttonMapper.STEP_BWD, AnalogInputWrapper(
            TimepointScrollBehaviour(this, PlaybackDirection.Backward), sciview.currentScene))

        mapper.bind(hmd, buttonMapper.TOGGLE_MENU, toggleMenu)
        mapper.bind(hmd, buttonMapper.CYCLE_MENU_BWD, cycleMenuPrevious)
        mapper.bind(hmd, buttonMapper.RADIUS_INCREASE, scaleCursorOrSpotsUp)
        mapper.bind(hmd, buttonMapper.RADIUS_DECREASE, scaleCursorOrSpotsDown)

        val leftAButtonBehavior = CycleMenuAndLockAxisBehaviour(this, OpenXRHMD.OpenXRButton.A, TrackerRole.LeftHand)
        leftAButtonBehavior.let {
            it.registerConfig()
            mapper.bind(hmd, buttonMapper.CYCLE_MENU_FWD, it)
        }

        val trackCellsWithController = ControllerTrackBehaviour(this)

        mapper.bind(hmd, buttonMapper.CONTROLLER_TRACKING, trackCellsWithController)

        val graphViewClick = ClickBehaviour { _, _ ->
            if (!cursor.showPointer) {return@ClickBehaviour}
            graphViewer.clickHovered()
        }

        hmd.addKeyBinding("graph view click", TrackerRole.RightHand, OpenXRHMD.OpenXRButton.Trigger)
        hmd.addBehaviour("graph view click", graphViewClick)

        mapper.bind(hmd, "addDeleteReset", AddDeleteResetBehavior(this))
        mapper.bind(hmd, "select", DragSelectBehavior(this))

        // this behavior is needed for touching the menu buttons
        VRTouch.createAndSet(
            sciview.currentScene,
            hmd,
            listOf(TrackerRole.RightHand),
            false,
            customTip = cursor.cursorPointer
        )

        VRPress.createAndSet(
            sciview.currentScene,
            hmd,
            listOf(OpenXRHMD.OpenXRButton.Trigger),
            listOf(TrackerRole.RightHand),
            customTip = cursor.cursorPointer
        )

        VRGrab.createAndSet(
            sciview.currentScene,
            hmd,
            listOf(OpenXRHMD.OpenXRButton.Trigger),
            listOf(TrackerRole.RightHand),
            customTip = cursor.cursorPointer
        )

        VRGrabTheWorld.createAndSet(
            sciview.currentScene,
            hmd,
            listOf(OpenXRHMD.OpenXRButton.Side),
            listOf(TrackerRole.LeftHand),
            grabButtonManager,
            onDrag = { delta ->
                leftVRMenu.grabber.nudgeHandlePosition(delta)
                graphViewer.grabber.nudgeHandlePosition(delta)
            }
        )

        val defaultCycleFwdLabel = mapper.getMapping(buttonMapper.CYCLE_MENU_FWD)?.label ?: ""

        VRTwoHandNodeTransform.createAndSet(
            hmd,
            OpenXRHMD.OpenXRButton.Side,
            sciview.currentScene,
            lockYaxis = false,
            target = volume,
            onStartCallback = {
                geometryHandler.setSpotVisibility(false)
                geometryHandler.setTrackVisibility(false)
                // always set volume to true during movement
                manvr3d.isVolumeVisible = volume.visible
                manvr3d.setVolumeOnlyVisibility(true)

                mapper.updateLabel(buttonMapper.CYCLE_MENU_FWD, "Reset",
                    Vector3f(1f, 0.5f, 0.5f))
            },
            onDragCallback = {
                updateLensAtCellPosition()
            },
            onEndCallback = {
                thread {
                    manvr3d.rebuildGeometry()
                    // Only re-enable the spots or tracks if they were enabled in the first place
                    geometryHandler.setSpotVisibility(manvr3d.isSpotVisible)
                    geometryHandler.setTrackVisibility(manvr3d.isTrackVisible)
                    // change volume visibility to what it was before
                    manvr3d.setVolumeOnlyVisibility(manvr3d.isVolumeVisible)
                    updateLensAtCellPosition()
                    mapper.updateLabel(
                        buttonMapper.CYCLE_MENU_FWD, defaultCycleFwdLabel,
                        buttonMapper.defaultColor
                    )
                }

            },
            resetRotationBtnManager = resetRotationBtnManager,
            resetRotationButton = MultiButtonManager.ButtonConfig(leftAButtonBehavior.button, leftAButtonBehavior.role)
        )

        // drag behavior can stay enabled regardless of current tool mode
        MoveSpotVRBehaviour.createAndSet(manvr3d, hmd,
            listOf(OpenXRHMD.OpenXRButton.Side), listOf(TrackerRole.RightHand),
            grabButtonManager,
            { cursor.getPosition() }
        )

        hmd.allowRepeats += OpenXRHMD.OpenXRButton.A to TrackerRole.RightHand
        logger.info("Registered VR controller bindings.")
    }

    /**
     * Launches a thread that updates the volume time points, the hedgehog visibility and reference target color.
     */
    fun launchUpdaterThread() {
        thread {
            while (!sciview.isInitialized) {
                Thread.sleep(200)
            }
            logger.debug("Launched updater thread")
            while (sciview.running && manvr3d.isVRactive) {
                if (playing || skipToNext || skipToPrevious) {
                    val oldTimepoint = volume.viewerState.currentTimepoint
                    if (skipToNext || playing) {
                        skipToNext = false
                        if (playDirection == PlaybackDirection.Forward) {
                            notifyObservers(oldTimepoint + 1)
                        } else {
                            notifyObservers(oldTimepoint - 1)
                        }
                    } else {
                        skipToPrevious = false
                        if (playDirection == PlaybackDirection.Forward) {
                            notifyObservers(oldTimepoint - 1)
                        } else {
                            notifyObservers(oldTimepoint + 1)
                        }
                    }
                    updateLensAtCellPosition()

                    if (hedgehogs.visible) {
                        if (hedgehogVisibility == HedgehogVisibility.PerTimePoint) {
                            hedgehogs.children.forEach { hh ->
                                val hedgehog = hh as InstancedNode
                                hedgehog.instances.forEach {
                                    if (it.metadata.isNotEmpty()) {
                                        it.visible =
                                            (it.metadata["spine"] as SpineMetadata).timepoint == volume.viewerState.currentTimepoint
                                    }
                                }
                            }
                        } else {
                            hedgehogs.children.forEach { hh ->
                                val hedgehog = hh as InstancedNode
                                hedgehog.instances.forEach { it.visible = true }
                            }
                        }
                    }

                    updateLoopActions.forEach { it.invoke() }
                }

                Thread.sleep((1000.0f / volumesPerSecond).toLong())
            }
            logger.info("CellTracking updater thread has stopped.")
        }
    }

    private val updateLoopActions: ArrayList<() -> Unit> = ArrayList()

    /** Allows hooking lambdas into the main update loop. This is needed for eye tracking related actions. */
    protected fun attachToLoop(action: () -> Unit) {
        updateLoopActions.add(action)
    }

    private var lastMenuProximity = false

    /** Thread for testing proximity of the cursor/pointer to the wrist menu.
     * Switches from cursor to pointer if the bounding spheres overlap. */
    fun launchMenuPointerIntersectionThread() = thread(isDaemon = true) {
        logger.info("Launched pointer menu intersection thread")
        while (sciview.running) {
            try {
                val pos = cursor.getPosition()

                val threshold = if (lastMenuProximity) 0.08f else 0.04f

                val nearMenu = ::leftVRMenu.isInitialized && leftVRMenu.isCursorNear(
                    pos, if (lastMenuProximity) 0.12f else 0.1f)
                val nearGraph = ::graphViewer.isInitialized && graphViewer.visible &&
                        graphViewer.grabber.distanceToBox(
                            graphViewer.grabber, graphViewer.boundingBox, pos) < threshold

                val near = nearMenu || nearGraph
                if (near != lastMenuProximity) {
                    cursor.switchSphereAndPointer(wantPointer = near)
                    lastMenuProximity = near
                }
            } catch (e: Exception) {
                logger.warn("Menu intersection failed: ${e.message}")
            }
            Thread.sleep(50)
        }
    }

    /** Head position in world space; combines the sciview camera's location with the [hmd] position. */
    fun headWorldPos(): Vector3f {
        sciview.camera?.let {
            return Vector3f(it.spatial().position).add(hmd.getPosition())
        }
        return Vector3f()
    }

    /** Updates the graph view layout or the style only, if [styleOnly] is true. */
    fun updateGraphView() {
        if (!::graphViewer.isInitialized) return
        graphViewer.refresh()
    }

    /** Samples a given [volume] from an [origin] point along a [direction].
     * @return a pair of lists, containing the samples and sample positions, respectively. */
    protected fun sampleRayThroughVolume(origin: Vector3f, direction: Vector3f, volume: Volume): Pair<List<Float>?, List<Vector3f>?> {
        val intersection = volume.spatial().intersectAABB(origin, direction.normalize(), ignoreChildren = true)

        if (intersection is MaybeIntersects.Intersection) {
            val localEntry = (intersection.relativeEntry)
            val localExit = (intersection.relativeExit)
            val (samples, samplePos) = volume.sampleRayGridTraversal(localEntry, localExit) ?: (null to null)
            val volumeScale = (volume as RAIVolume).getVoxelScale()
            return (samples?.map { it ?: 0.0f } to samplePos?.map { it?.mul(volumeScale) ?: Vector3f(0f) })
        } else {
            logger.warn("Ray didn't intersect volume! Origin was $origin, direction was $direction.")
        }
        return (null to null)
    }

    open fun addSpine(center: Vector3f, direction: Vector3f, volume: Volume, confidence: Float, timepoint: Int) {
        val cam = sciview.camera as? DetachedHeadCamera ?: return
        val sphere = volume.boundingBox?.getBoundingSphere() ?: return

        val sphereDirection = sphere.origin.minus(center)
        val sphereDist =
            sqrt(sphereDirection.x * sphereDirection.x + sphereDirection.y * sphereDirection.y + sphereDirection.z * sphereDirection.z) - sphere.radius

        val p1 = center
        val temp = direction.mul(sphereDist + 2.0f * sphere.radius)
        val p2 = Vector3f(center).add(temp)

        val spine = (hedgehogs.children.last() as InstancedNode).addInstance()
        spine.spatial().orientBetweenPoints(p1, p2, true, true)
        spine.visible = false

        val intersection = volume.spatial().intersectAABB(p1, (p2 - p1).normalize(), true)

        if (volume.boundingBox?.isInside(cam.spatial().position)!!) {
            logger.info("Can't track inside the volume! Please move out of the volume and try again")
            return
        }
        if(intersection is MaybeIntersects.Intersection) {
            // get local entry and exit coordinates, and convert to UV coords
            val localEntry = (intersection.relativeEntry)
            val localExit = (intersection.relativeExit)
            // TODO We dont need the local direction for grid traversal, but its still in the spine metadata for now
            val localDirection = Vector3f(0f)
            val (samples, samplePos) = volume.sampleRayGridTraversal(localEntry, localExit) ?: (null to null)
            val volumeScale = (volume as RAIVolume).getVoxelScale()

            if (samples != null && samplePos != null) {
                val metadata = SpineMetadata(
                    timepoint,
                    center,
                    direction,
                    intersection.distance,
                    localEntry,
                    localExit,
                    localDirection,
                    cam.headPosition,
                    cam.headOrientation,
                    cam.spatial().position,
                    confidence,
                    samples.map { it ?: 0.0f },
                    samplePos.map { it?.mul(volumeScale) ?: Vector3f(0f) }
                )
                val count = samples.filterNotNull().count { it > 0.2f }

                spine.metadata["spine"] = metadata
                spine.instancedProperties["ModelMatrix"] = { spine.spatial().world }
                // TODO: Show confidence as color for the spine
                spine.instancedProperties["Color"] =
                    { Vector4f(confidence, timepoint.toFloat() / volume.timepointCount, count.toFloat(), 1.0f) }
            }
        }
    }

    protected fun writeHedgehogToFile(hedgehog: InstancedNode, hedgehogId: Int) {
        val hedgehogFile =
            sessionDirectory.resolve("Hedgehog_${hedgehogId}_${SystemHelpers.formatDateTime()}.csv").toFile()
        val hedgehogFileWriter = hedgehogFile.bufferedWriter()
        hedgehogFileWriter.write("Timepoint;Origin;Direction;LocalEntry;LocalExit;LocalDirection;HeadPosition;HeadOrientation;Position;Confidence;Samples\n")

        val spines = hedgehog.instances.mapNotNull { spine ->
            spine.metadata["spine"] as? SpineMetadata
        }

        spines.forEach { metadata ->
            hedgehogFileWriter.write(
                "${metadata.timepoint};${metadata.origin};${metadata.direction};${metadata.localEntry};${metadata.localExit};" +
                        "${metadata.localDirection};${metadata.headPosition};${metadata.headOrientation};" +
                        "${metadata.position};${metadata.confidence};${metadata.samples.joinToString(";")
                        }\n"
            )
        }
        hedgehogFileWriter.close()
        logger.info("Wrote hedgehog to file ${hedgehogFile.name}")
    }

    protected fun writeTrackToFile(
        points: List<Pair<Vector3f, SpineGraphVertex>>,
        hedgehogId: Int
    ) {
        val trackFile = sessionDirectory.resolve("Tracks.tsv").toFile()
        val trackFileWriter = BufferedWriter(FileWriter(trackFile, true))
        if(!trackFile.exists()) {
            trackFile.createNewFile()
            trackFileWriter.write("# BionicTracking cell track listing for ${sessionDirectory.fileName}\n")
            trackFileWriter.write("# TIME\tX\tYt\t\tZ\tTRACK_ID\tPARENT_TRACK_ID\tSPOT\tLABEL\n")
        }

        trackFileWriter.newLine()
        trackFileWriter.newLine()
        val parentId = 0
        trackFileWriter.write("# START OF TRACK $hedgehogId, child of $parentId\n")
        val volumeDimensions = volume.getDimensions()
        points.windowed(2, 1).forEach { pair ->
            val p = Vector3f(pair[0].first).mul(Vector3f(volumeDimensions)) // direct product
            val tp = pair[0].second.timepoint
            trackFileWriter.write("$tp\t${p.x()}\t${p.y()}\t${p.z()}\t${hedgehogId}\t$parentId\t0\t0\n")
        }

        trackFileWriter.close()
    }

    /**
     * Stops the current VR tracking environment and restore the original state.
     * This method should be overridden if functionality is extended, to make sure any extra objects are also deleted.
     */
    open fun stop() {
        logger.debug("Objects in the scene: ${sciview.allSceneNodes.map { it.name }}")
        if (::lightTetrahedron.isInitialized) {
            lightTetrahedron.forEach { sciview.deleteNode(it) }
        }
        // Try to find and delete possibly existing VR objects
        listOf("Shell", "leftHand", "rightHand").forEach {
            val n = sciview.find(it)
            n?.let { sciview.deleteNode(n) }
        }
        rightVRController?.model?.let {
            sciview.deleteNode(it)
        }
        leftVRController?.model?.let {
            sciview.deleteNode(it)
        }

        if (::thumbstickMovement.isInitialized) {
            thumbstickMovement.deregisterBehavior()
        }

        graphViewer.stopHoverThread()

        logger.info("Cleaned up basic VR objects. Objects left: ${sciview.allSceneNodes.map { it.name }}")

        sciview.toggleVRRendering()

        if (isLensingActive) {
            isLensingActive = false
            fileLogger.endLensing()
        }
        logger.info("Shut down and disabled VR environment.")
        manvr3d.rebuildGeometry()
    }

}
