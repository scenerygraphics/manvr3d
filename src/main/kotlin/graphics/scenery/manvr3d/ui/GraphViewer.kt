package graphics.scenery.manvr3d.ui

import graphics.scenery.Camera
import graphics.scenery.Icosphere
import graphics.scenery.InstancedNode
import graphics.scenery.Mesh
import graphics.scenery.OrientedBoundingBox
import graphics.scenery.ShaderMaterial
import graphics.scenery.controls.CursorTool
import graphics.scenery.controls.OpenXRHMD
import graphics.scenery.manvr3d.Manvr3dMain
import graphics.scenery.primitives.Cylinder
import graphics.scenery.ui.GrabHandleElement
import org.joml.Matrix4f
import org.joml.Quaternionf
import org.joml.Vector3f
import org.joml.Vector4f
import org.mastodon.graph.GraphListener
import org.mastodon.mamut.ProjectModel
import org.mastodon.mamut.model.Link
import org.mastodon.mamut.model.Spot
import sc.iview.SciView
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.LinkedBlockingQueue
import kotlin.concurrent.thread
import kotlin.math.max
import kotlin.math.min

class GraphViewer(
    sv: SciView,
    val mastodon: ProjectModel,
    private val hmd: OpenXRHMD,
    cursor: CursorTool,
    private val camera: Camera?,
    val updateQueue: LinkedBlockingQueue<() -> Unit>,
    private val manvr3d: Manvr3dMain,
    /** When positioning the menu, use the position provided by this callback. */
    spawnPosition: (() -> Vector3f)?,
    /** Returns the cursor tip in world space, or null if unavailable. Polled by the hover thread. */
    private val cursorWorldPosition: () -> Vector3f?,
    /** Returns whether the cursor is near. Only performs hover checking if that is the case. */
    private val isCursorNear: () -> Boolean,
    /** Called with the spot's timepoint when the user clicks a spot. */
    var onTimepointRequested: ((Int) -> Unit)? = null
) : Mesh("GraphViewer") {

    /** Panel size in local units. */
    var panelWidth = 0.3f
    var panelHeight = 0.4f
    val panelMargin = 0.03f

    var maxColumnSpacing = 0.05f
    /** Max distance between cursor and spot center (local units) to count as hover. */
    var hoverDistance = 0.02f
    var currentTpScale = 1.5f

    private val selectedColor = Vector4f(1f, 0.25f, 0.25f, 1f)
    var hoverColor = Vector4f(1f, 0.4f, 0.4f, 1f)
    private val linkColor = Vector4f(0.8f, 0.8f, 0.8f, 1f)

    val spotPool: MutableList<InstancedNode.Instance> = ArrayList(500)
    val linkPool: MutableList<InstancedNode.Instance> = ArrayList(500)

    private var spotInstancer: InstancedNode? = null
    private var linkInstancer: InstancedNode? = null

    val sphere = Icosphere(1f, 2)
    val cylinder = Cylinder(1f, 1f, 6, true, true)

    /** Timepoint of the main view. Setting it only restyles, it never navigates. */
    var currentTp = 0
        set(value) {
            if (field == value) return
            field = value
            if (visible) {
                requestStyleRefresh()
            }
        }

    @Volatile private var hoveredSpotId: Int? = null
    private var hoverThread: Thread? = null

    /** IDs deleted since the last build. Pool indices get reused, so these are never safe anchors. */
    private val removedSpotIds = ConcurrentHashMap.newKeySet<Int>()

    /** One spot (= one timepoint) inside a branch. [id] is the Mastodon internalPoolIndex. */
    class SpotNode(val id: Int, val tp: Int) {
        val pos = Vector3f()
        var inst: InstancedNode.Instance? = null
        /** Read by the instance's Color property on every buffer push. */
        val color = Vector4f(1f)
    }

    override var visible = false
        set(value) {
            field = value
            onVisibilityChanged(value)
        }

    /** Chain of spots between two divisions. Plain class on purpose: parent <-> children cycles
     * would make data class toString/hashCode recurse forever. */
    class BranchNode(val parent: BranchNode?) {
        val spots = mutableListOf<SpotNode>()
        val children = mutableListOf<BranchNode>()
        var column = 0f
        val id get() = spots.first().id
        val tpStart get() = spots.first().tp
        val tpEnd get() = spots.last().tp
        fun walk(action: (BranchNode) -> Unit) {
            action(this)
            children.forEach { it.walk(action) }
        }
    }

    class TreeSnapshot(
        val root: BranchNode,
        val spotsById: Map<Int, SpotNode>,
        initialSelection: Int?,
        tpSpacing: Float,
        colSpacing: Float
    ) {
        @Volatile var selectedSpotId : Int? = initialSelection
        val spotRadius = max(min(tpSpacing, colSpacing) * 0.25f, 0.003f)
    }

    @Volatile var snapshot: TreeSnapshot? = null
        private set

    /** After a graph rebuild with potentially deleted indices, we can't use the same snapshot anymore. */
    @Volatile private var snapshotInvalidated = false

    val grabber = GrabHandleElement(
        scene = sv.currentScene,
        cursor = cursor,
        hmd = hmd,
        camera = camera,
        spawnPosition = spawnPosition,
        dragCallback = { pushInstanceTransforms() },
        nudgeCallback = { pushInstanceTransforms() }
    )

    init {
        grabber.visible = false
        generateBoundingBox()

        mastodon.model.graph.addGraphListener(object : GraphListener<Spot, Link> {
            override fun vertexRemoved(vertex: Spot) {
                if (snapshot != null) removedSpotIds += vertex.internalPoolIndex
            }
            override fun graphRebuilt() { snapshotInvalidated = true } // load/clear, all IDs meaningless
            override fun vertexAdded(vertex: Spot) {}
            override fun edgeAdded(edge: Link) {}
            override fun edgeRemoved(edge: Link) {}
        })
    }

    private fun onVisibilityChanged(visible: Boolean) {
        logger.info("Changing graph viewer visibility to $visible")
        grabber.visible = visible
        if (!visible) {
            hoveredSpotId = null
            clearTree()
            return
        }
        if (hoverThread == null) {
            startHoverThread()
        }
        // Try to build a graph if a spot is currently selected
        syncWithSelection()
        // Regenerate this bounding box to be safe
        generateBoundingBox()
        grabber.spatial {
            position = grabber.spawnPosition?.invoke() ?: Vector3f()
            needsUpdate = true
        }
        grabber.faceHmd()
        pushInstanceTransforms()
    }

    /** Needs to be hooked up to Mastodon's selection listener. Restyles if the selected spot is
     * already part of the tree, rebuilds the tree otherwise. */
    fun refresh() {
        if (!visible) return
        val selectedId = selectedSpotId()
        val currentSnapshot = snapshot
        when {
            // Nothing selected: keep the last tree, drop the highlight, just recolor
            selectedId == null -> {
                currentSnapshot?.selectedSpotId = null
                refreshStyles()
            }
            // Selection inside the current tree: cheap path
            currentSnapshot != null && selectedId in currentSnapshot.spotsById -> {
                currentSnapshot.selectedSpotId = selectedId
                refreshStyles()
            }
            // Selection somewhere else: full rebuild
            layout() -> buildTree()
            else -> clearTree()
        }
    }

    /** Selects the hovered spot in Mastodon and requests a jump to its timepoint.
     * Needs to be called from the controller's click behavior.
     * @return true if a spot was hovered and the click was consumed. */
    fun clickHovered(): Boolean {
        val spotId = hoveredSpotId ?: return false
        val spot = snapshot?.spotsById?.get(spotId) ?: return false
        selectInMastodon(spotId)
        onTimepointRequested?.invoke(spot.tp)
        currentTp = spot.tp
        return true
    }

    /** Reads the current selection from Mastodon, extracts the whole lineage tree it belongs to
     * and computes the 2D layout. Keeps the old snapshot if nothing is selected.
     * @return true if a new snapshot was created. */
    fun layout(): Boolean {
        val graph = mastodon.model.graph
        graph.lock.readLock().lock()
        val (selectedId, root) = try {
            val selectedId = selectedSpotId()
            // No selection: fall back to a surviving spot of the previous tree (e.g. after a deletion)
            val anchorId = selectedId ?: fallbackAnchorId() ?: return false
            selectedId to collectBranch(findRootId(anchorId), null, HashSet())
        } finally {
            graph.lock.readLock().unlock()
        }

        removedSpotIds.clear()
        snapshotInvalidated = false

        // Post-order column assignment: leaves get consecutive columns, parents are centered over their children
        val leafCounter = intArrayOf(0)
        assignColumns(root, leafCounter)
        val leafCount = leafCounter[0]
        var tpMax = root.tpEnd
        root.walk { tpMax = max(tpMax, it.tpEnd) }
        val tpMin = root.tpStart
        val tpSpacing = panelHeight / max(1, tpMax - tpMin)
        val colSpacing = 0.012f
        val xOffset = (leafCount - 1) / 2f

        val spotsById = HashMap<Int, SpotNode>()
        root.walk { branch ->
            val x = (branch.column - xOffset) * colSpacing
            branch.spots.forEach { spot ->
                spot.pos.set(x, panelHeight + panelMargin - (spot.tp - tpMin) * tpSpacing, 0f)
                spotsById[spot.id] = spot
            }
        }
        snapshot = TreeSnapshot(root, spotsById, selectedId, tpSpacing, colSpacing)
        logger.debug("Layouted a branch graph")
        return true
    }

    /** Turns the current [snapshot] into instanced geometry. Should run on the scene update thread/queue. */
    fun buildTree() {
        val currentSnapshot = snapshot ?: return
        if (spotInstancer == null || linkInstancer == null) {
            initInstancers()
        }
        val spots = spotInstancer!!
        val links = linkInstancer!!
        val linkRadius = currentSnapshot.spotRadius * 0.5f
        var spotIndex = 0
        var linkIndex = 0
        currentSnapshot.root.walk { branch ->
            branch.spots.forEachIndexed { index, spot ->
                val inst = obtain(spotPool, spots, spotIndex++)
                inst.spatial {
                    position = Vector3f(spot.pos)
                    needsUpdate = true
                }
                // Bound once, styling only mutates spot.color afterwards
                inst.instancedProperties["Color"] = { spot.color }
                spot.inst = inst
                if (index > 0) {
                    placeLink(obtain(linkPool, links, linkIndex++),
                        branch.spots[index - 1].pos, spot.pos, linkRadius)
                }
            }
            // Division link from the parent's last spot to this branch's first spot
            branch.parent?.let { parent ->
                placeLink(obtain(linkPool, links, linkIndex++),
                    parent.spots.last().pos, branch.spots.first().pos, linkRadius)
            }
        }
        for (index in spotIndex until spotPool.size) spotPool[index].visible = false
        for (index in linkIndex until linkPool.size) linkPool[index].visible = false
        refreshStyles()
        generateBoundingBox()
        logger.debug("Built a branch graph")
    }

    /** Hides all geometry and drops the snapshot, so the hover and click paths become no-ops. */
    fun clearTree() {
        snapshot = null
        hoveredSpotId = null
        spotPool.forEach { it.visible = false }
        linkPool.forEach { it.visible = false }
        pushInstanceTransforms()
    }

    fun onGraphChanged() {
        if (visible) syncWithSelection()
    }

    /** Mirrors the current Mastodon selection: builds the tree if something is selected, clears it otherwise. */
    private fun syncWithSelection() {
        updateQueue.offer {
            if (layout()) {
                buildTree()
            } else {
                clearTree()
            }
        }
    }

    /** First surviving spot of the old tree in DFS order from its root. Null if there is no trustworthy old tree. */
    private fun fallbackAnchorId(): Int? {
        if (snapshotInvalidated) return null
        val oldSnapshot = snapshot ?: return null
        var anchorId: Int? = null
        oldSnapshot.root.walk { branch ->
            if (anchorId == null) anchorId = branch.spots.firstOrNull { it.id !in removedSpotIds }?.id
        }
        return anchorId
    }

    /** Recomputes color and scale of all spots from selection, current timepoint and hover state,
     * then pushes the buffers. No relayout, no Mastodon access. */
    fun refreshStyles() {
        val currentSnapshot = snapshot ?: return
        val hovered = hoveredSpotId
        val graph = mastodon.model.graph
        val spotRef = graph.vertexRef()
        graph.lock.readLock().lock()
        try {
            for (spotNode in currentSnapshot.spotsById.values) {
                val inst = spotNode.inst ?: continue
                // Deleted but not yet rebuilt: the pool slot may already belong to another spot
                if (spotNode.id in removedSpotIds) continue
                val isCurrentTp = spotNode.tp == currentTp
                val baseColor = when (spotNode.id) {
                    hovered -> hoverColor
                    currentSnapshot.selectedSpotId -> selectedColor
                    else -> {
                        graph.graphIdBimap.getVertex(spotNode.id, spotRef)
                        manvr3d.geometryHandler.getBaseSpotColor(
                            spotRef, manvr3d.geometryHandler.elephantThreshold, manvr3d.currentColorizer)
                    }
                }
                spotNode.color.set(baseColor)
                inst.spatial {
                    scale = Vector3f(currentSnapshot.spotRadius * if (isCurrentTp) currentTpScale else 1f)
                    needsUpdate = true
                }
            }
        } finally {
            graph.lock.readLock().unlock()
            graph.releaseRef(spotRef)
        }
        pushInstanceTransforms()
    }

    private fun requestStyleRefresh() {
        updateQueue.offer { refreshStyles() }
    }

    private fun startHoverThread() {
        hoverThread = thread(isDaemon = true, name = "GraphViewerHover") {
            try {
                while (!Thread.currentThread().isInterrupted) {
                    if (visible && isCursorNear()) {
                        updateHover()
                        Thread.sleep(30)
                    } else {
                        Thread.sleep(200)
                    }
                }
            } catch (_: InterruptedException) {
                // shutting down
            }
        }
    }

    fun stopHoverThread() {
        hoverThread?.interrupt()
        hoverThread = null
    }

    /** Finds the spot closest to the cursor in the grabber's local space. */
    private fun updateHover() {
        val currentSnapshot = snapshot ?: return
        val cursorWorld = cursorWorldPosition()
        if (cursorWorld == null) {
            setHovered(null)
            return
        }
        val cursorLocal = Matrix4f(grabber.spatial().world).invert().transformPosition(Vector3f(cursorWorld))
        val maxDistanceSquared = hoverDistance * hoverDistance
        var closestId: Int? = null
        var closestDistanceSquared = maxDistanceSquared
        for (spot in currentSnapshot.spotsById.values) {
            val distanceSquared = spot.pos.distanceSquared(cursorLocal)
            if (distanceSquared < closestDistanceSquared) {
                closestDistanceSquared = distanceSquared
                closestId = spot.id
            }
        }
        setHovered(closestId)
    }

    private fun setHovered(spotId: Int?) {
        if (spotId == hoveredSpotId) return
        hoveredSpotId = spotId
        requestStyleRefresh()
    }

    private fun selectInMastodon(spotId: Int) {
        val graph = mastodon.model.graph
        val spotRef = graph.vertexRef()
        graph.lock.readLock().lock()
        try {
            val spot = graph.graphIdBimap.getVertex(spotId, spotRef)
            val selection = mastodon.selectionModel
            // Pause so listeners fire once instead of twice (clear + select)
            selection.pauseListeners()
            try {
                selection.clearSelection()
                selection.setSelected(spot, true)
            } finally {
                selection.resumeListeners()
            }
            mastodon.focusModel.focusVertex(spot)
        } finally {
            graph.lock.readLock().unlock()
            graph.releaseRef(spotRef)
        }
    }

    /** Selected vertex first, then the source of a selected edge, then the focused vertex.
     * Takes the read lock itself; it's reentrant, so calling this while already holding it is fine. */
    private fun selectedSpotId(): Int? {
        val graph = mastodon.model.graph
        val ref = graph.vertexRef()
        graph.lock.readLock().lock()
        try {
            val selection = mastodon.selectionModel
            if (!selection.selectedVertices.isEmpty()) return selection.selectedVertices.first().internalPoolIndex
            if (!selection.selectedEdges.isEmpty()) return selection.selectedEdges.first().getSource(ref).internalPoolIndex
            return mastodon.focusModel.getFocusedVertex(ref)?.internalPoolIndex
        } finally {
            graph.lock.readLock().unlock()
            graph.releaseRef(ref)
        }
    }

    /** Walks incoming edges until a spot without parents is found.
     * On merges this follows the first parent only. */
    private fun findRootId(spotId: Int): Int {
        val graph = mastodon.model.graph
        val currentRef = graph.vertexRef()
        val scratchRef = graph.vertexRef()
        try {
            var current = graph.graphIdBimap.getVertex(spotId, currentRef)
            var scratch = scratchRef
            while (current.incomingEdges().size() > 0) {
                current.incomingEdges().first().getSource(scratch)
                val previous = current
                current = scratch
                scratch = previous
            }
            return current.internalPoolIndex
        } finally {
            graph.releaseRef(currentRef)
            graph.releaseRef(scratchRef)
        }
    }

    /** Collects one branch starting at [startId] (follows 1-out/1-in chains), then recurses into child branches.
     * Works on IDs between steps because Mastodon refs are reused proxies. */
    private fun collectBranch(startId: Int, parent: BranchNode?, visited: MutableSet<Int>): BranchNode {
        val graph = mastodon.model.graph
        val currentRef = graph.vertexRef()
        val nextRef = graph.vertexRef()
        val branch = BranchNode(parent)
        val childStarts = mutableListOf<Pair<String, Int>>()
        try {
            var current = graph.graphIdBimap.getVertex(startId, currentRef)
            var next = nextRef
            while (true) {
                visited += current.internalPoolIndex
                branch.spots += SpotNode(current.internalPoolIndex, current.timepoint)
                val outgoing = current.outgoingEdges()
                if (outgoing.size() == 1) {
                    outgoing.first().getTarget(next)
                    if (next.incomingEdges().size() == 1 && next.internalPoolIndex !in visited) {
                        val previous = current
                        current = next
                        next = previous
                        continue
                    }
                }
                // Division, merge target or track end: remember the children and stop this branch
                outgoing.forEach { edge ->
                    edge.getTarget(next)
                    if (next.internalPoolIndex !in visited) childStarts += next.label to next.internalPoolIndex
                }
                break
            }
        } finally {
            graph.releaseRef(currentRef)
            graph.releaseRef(nextRef)
        }
        // Deterministic left/right order. TODO: sort by something more meaningful (position, tag)
        childStarts.sortWith(compareBy({ it.first }, { it.second }))
        for ((_, childId) in childStarts) {
            if (childId in visited) continue // already reached through a sibling (merge)
            branch.children += collectBranch(childId, branch, visited)
        }
        return branch
    }

    private fun assignColumns(branch: BranchNode, leafCounter: IntArray) {
        if (branch.children.isEmpty()) {
            branch.column = (leafCounter[0]++).toFloat()
            return
        }
        branch.children.forEach { assignColumns(it, leafCounter) }
        branch.column = (branch.children.first().column + branch.children.last().column) / 2f
    }

    private fun initInstancers() {
        listOf(sphere, cylinder).forEach { mesh ->
            mesh.setMaterial(ShaderMaterial.fromFiles("DeferredInstancedColor.vert", "DeferredInstancedColor.frag")) {
                diffuse = Vector3f(1f)
                ambient = Vector3f(1f)
                specular = Vector3f(0f)
                metallic = 0f
                roughness = 1f
            }
        }
        spotInstancer = InstancedNode(sphere).apply {
            name = "GraphViewerSpots"
            instancedProperties["Color"] = { Vector4f(1f) }
        }
        linkInstancer = InstancedNode(cylinder).apply {
            name = "GraphViewerLinks"
            instancedProperties["Color"] = { linkColor }
        }
        grabber.addChild(spotInstancer!!)
        grabber.addChild(linkInstancer!!)
    }

    /** Recomputes world matrices of all instances against the grabber's current transform and pushes them. */
    private fun pushInstanceTransforms() {
        // Grabber's own world may still be stale this frame, force it first
        grabber.spatial().updateWorld(recursive = false, force = true)
        for (inst in spotPool) if (inst.visible) inst.spatial().updateWorld(recursive = false, force = true)
        for (inst in linkPool) if (inst.visible) inst.spatial().updateWorld(recursive = false, force = true)
        spotInstancer?.updateInstanceBuffers()
        linkInstancer?.updateInstanceBuffers()
    }

    private fun obtain(
        pool: MutableList<InstancedNode.Instance>,
        instancer: InstancedNode,
        index: Int
    ): InstancedNode.Instance {
        val inst = if (index < pool.size) pool[index] else instancer.addInstance().also {
            it.parent = grabber
            pool += it
        }
        inst.visible = true
        return inst
    }

    /** Places a unit cylinder (base at origin, extending along +Y) between [from] and [to]. */
    private fun placeLink(inst: InstancedNode.Instance, from: Vector3f, to: Vector3f, radius: Float) {
        val direction = Vector3f(to).sub(from)
        val length = direction.length()
        inst.spatial {
            position = Vector3f(from)
            rotation = Quaternionf().rotationTo(Vector3f(0f, 1f, 0f), direction.normalize())
            scale = Vector3f(radius, length, radius)
            needsUpdate = true
        }
        inst.instancedProperties["Color"] = { linkColor }
    }

    override fun generateBoundingBox(includeChildren: Boolean): OrientedBoundingBox {
        val padding = 0.02f

        boundingBox = OrientedBoundingBox(
            this,
            -panelWidth / 2f - padding, panelMargin - padding, -padding,
            panelWidth / 2f + padding, panelMargin + panelHeight + padding, padding
        )
        return boundingBox!!
    }

}
