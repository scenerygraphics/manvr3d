package graphics.scenery.manvr3d.ui

import graphics.scenery.Camera
import graphics.scenery.Icosphere
import graphics.scenery.InstancedNode
import graphics.scenery.Mesh
import graphics.scenery.ShaderMaterial
import graphics.scenery.attribute.spatial.Spatial
import graphics.scenery.controls.CursorTool
import graphics.scenery.controls.OpenXRHMD
import graphics.scenery.primitives.Cylinder
import graphics.scenery.ui.GrabHandleElement
import org.joml.Quaternionf
import org.joml.Vector3f
import org.joml.Vector4f
import org.mastodon.mamut.ProjectModel
import sc.iview.SciView
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.LinkedBlockingQueue
import kotlin.collections.set
import kotlin.math.max
import kotlin.math.min

class GraphViewer(
    sv: SciView,
    val mastodon: ProjectModel,
    private val hmd: OpenXRHMD,
    cursor: CursorTool,
    private val camera: Camera?,
    val updateQueue: LinkedBlockingQueue<() -> Unit>,
    /** When positioning the menu, use the position provided by this callback. */
    spawnPosition: (() -> Vector3f)?
) : Mesh("GraphViewer") {

    /** Panel size in local units. */
    var panelWidth = 0.3f
    var panelHeight = 0.4f
    var maxColumnSpacing = 0.08f

    val spotPool: MutableList<InstancedNode.Instance> = ArrayList(500)
    val linkPool: MutableList<InstancedNode.Instance> = ArrayList(500)

    private var spotInstancer: InstancedNode? = null
    private var linkInstancer: InstancedNode? = null

    val sphere = Icosphere(1f, 2)
    val cylinder = Cylinder(1f, 1f, 6, true, true)

    /** Allows finding a spot instance based on a spot pool index. */
    private val spotToInstanceMap = ConcurrentHashMap<Int, InstancedNode.Instance>()
    /** Allows finding a spot pool index based on a spot instance. */
    private val instanceToSpotMap = ConcurrentHashMap<InstancedNode.Instance, Int>()

    /** One spot (= one timepoint) inside a branch. [id] is the Mastodon internalPoolIndex. */
    class SpotNode(val id: Int, val tp: Int) {
        val pos = Vector3f()
        var inst: InstancedNode.Instance? = null
    }

    override var visible = false
        set(value) {
            field = value
            changeVisibility(value)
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
        val selectedSpotId: Int,
        val tpSpacing: Float,
        val colSpacing: Float
    )

    @Volatile var snapshot: TreeSnapshot? = null
        private set

    val grabber = GrabHandleElement(
        scene = sv.currentScene,
        cursor = cursor,
        hmd = hmd,
        camera = camera,
        spawnPosition = spawnPosition,
        dragCallback = { node ->
            logger.info("updating graph viewer position")
            pushInstanceTransforms()
        }
    )

    init {
        grabber.visible = false
    }

    private fun changeVisibility(visible: Boolean) {
        logger.info("Changing graph viewer visibility to $visible")
        grabber.visible = visible
        if (!visible) {
            return
        }
        // Regenerate this bounding box to be safe
        generateBoundingBox()
        grabber.spatial {
            position = grabber.spawnPosition?.invoke() ?: Vector3f()
            needsUpdate = true
        }
        grabber.faceHmd()
        pushInstanceTransforms()
    }

    /** Reads the current selection from Mastodon, extracts the whole lineage tree it belongs to
     * and computes the 2D layout. Keeps the old snapshot if nothing is selected.
     * @return true if a new snapshot was created. */
    fun layoutSelection(): Boolean {
        val graph = mastodon.model.graph
        graph.lock.readLock().lock()
        val (root, selId) = try {
            val selId = selectedSpotId() ?: return false
            val rootId = findRootId(selId)
            collectBranch(rootId, null, HashSet()) to selId
        } finally {
            graph.lock.readLock().unlock()
        }
        // Post-order column assignment: leaves get consecutive columns, parents are centered over their children
        val leafCounter = intArrayOf(0)
        assignColumns(root, leafCounter)
        val leafCount = leafCounter[0]
        var tpMax = root.tpEnd
        root.walk { tpMax = max(tpMax, it.tpEnd) }
        val tpMin = root.tpStart
        val tpSpacing = panelHeight / max(1, tpMax - tpMin)
        val colSpacing = min(panelWidth / max(1, leafCount - 1), maxColumnSpacing)
        val xOffset = (leafCount - 1) / 2f
        val margin = 0.03f
        root.walk { branch ->
            val x = (branch.column - xOffset) * colSpacing
            branch.spots.forEach { spot ->
                spot.pos.set(x, panelHeight + margin - (spot.tp - tpMin) * tpSpacing, 0f)
            }
        }
        snapshot = TreeSnapshot(root, selId, tpSpacing, colSpacing)
        logger.info("Layouted a branch graph")
        return true
    }

    /** Turns the current [snapshot] into instanced geometry. Should run oon the scene update thread/queue. */
    fun buildTree() {
        val snap = snapshot ?: return
        if (spotInstancer == null) initInstancers()
        val spots = spotInstancer!!
        val links = linkInstancer!!
        spotToInstanceMap.clear()
        instanceToSpotMap.clear()
        val spotRadius = min(snap.tpSpacing, snap.colSpacing) * 0.35f
        val linkRadius = spotRadius * 0.4f
        val selectedColor = Vector4f(1f, 0.25f, 0.25f, 1f)
        val defaultColor = Vector4f(1f)
        var s = 0
        var l = 0
        snap.root.walk { b ->
            b.spots.forEachIndexed { i, sn ->
                val inst = obtain(spotPool, spots, s++)
                inst.spatial {
                    position = Vector3f(sn.pos)
                    scale = Vector3f(spotRadius)
                    needsUpdate = true
                }
                val col = if (sn.id == snap.selectedSpotId) selectedColor else defaultColor
                inst.instancedProperties["Color"] = { col }
                sn.inst = inst
                spotToInstanceMap[sn.id] = inst
                instanceToSpotMap[inst] = sn.id
                if (i > 0) {
                    placeLink(
                        obtain(linkPool, links, l++),
                        b.spots[i - 1].pos, sn.pos, linkRadius
                    )
                }
            }
            // Division link from the parent's last spot to this branch's first spot
            b.parent?.let { p ->
                placeLink(
                    obtain(linkPool, links, l++),
                    p.spots.last().pos,
                    b.spots.first().pos,
                    linkRadius
                )
            }
        }
        for (i in s until spotPool.size) spotPool[i].visible = false
        for (i in l until linkPool.size) linkPool[i].visible = false
        pushInstanceTransforms()
        generateBoundingBox()
        logger.info("Built a branch graph")
    }

    /** Selected vertex first, then the source of a selected edge, then the focused vertex. */
    private fun selectedSpotId(): Int? {
        val graph = mastodon.model.graph
        val ref = graph.vertexRef()
        try {
            val sel = mastodon.selectionModel
            if (!sel.selectedVertices.isEmpty()) return sel.selectedVertices.iterator().next().internalPoolIndex
            if (!sel.selectedEdges.isEmpty()) return sel.selectedEdges.iterator().next().getSource(ref).internalPoolIndex
            return mastodon.focusModel.getFocusedVertex(ref)?.internalPoolIndex
        } finally {
            graph.releaseRef(ref)
        }
    }

    /** Walks incoming edges until a spot without parents is found.
     * On merges this follows the first parent only. */
    private fun findRootId(spotId: Int): Int {
        val graph = mastodon.model.graph
        val a = graph.vertexRef()
        val b = graph.vertexRef()
        try {
            var cur = graph.graphIdBimap.getVertex(spotId, a)
            var other = b
            while (cur.incomingEdges().size() > 0) {
                cur.incomingEdges().iterator().next().getSource(other)
                val tmp = cur
                cur = other
                other = tmp
            }
            return cur.internalPoolIndex
        } finally {
            graph.releaseRef(a)
            graph.releaseRef(b)
        }
    }

    /** Collects one branch starting at [startId] (follows 1-out/1-in chains), then recurses into child branches.
     * Works on IDs between steps because Mastodon refs are reused proxies. */
    private fun collectBranch(startId: Int, parent: BranchNode?, visited: MutableSet<Int>): BranchNode {
        val graph = mastodon.model.graph
        val a = graph.vertexRef()
        val b = graph.vertexRef()
        val branch = BranchNode(parent)
        val childStarts = mutableListOf<Pair<String, Int>>()
        try {
            var cur = graph.graphIdBimap.getVertex(startId, a)
            var next = b
            while (true) {
                visited += cur.internalPoolIndex
                branch.spots += SpotNode(cur.internalPoolIndex, cur.timepoint)
                val out = cur.outgoingEdges()
                if (out.size() == 1) {
                    out.iterator().next().getTarget(next)
                    if (next.incomingEdges().size() == 1 && next.internalPoolIndex !in visited) {
                        val tmp = cur; cur = next; next = tmp
                        continue
                    }
                }
                // Division, merge target or track end: remember the children and stop this branch
                out.forEach { e ->
                    e.getTarget(next)
                    if (next.internalPoolIndex !in visited) childStarts += next.label to next.internalPoolIndex
                }
                break
            }
        } finally {
            graph.releaseRef(a)
            graph.releaseRef(b)
        }
        // Deterministic left/right order. TODO: sort by something more meaningful (position, tag)
        childStarts.sortWith(compareBy({ it.first }, { it.second }))
        for ((_, id) in childStarts) {
            if (id in visited) continue // already reached through a sibling (merge)
            branch.children += collectBranch(id, branch, visited)
        }
        return branch
    }

    private fun assignColumns(b: BranchNode, counter: IntArray) {
        if (b.children.isEmpty()) {
            b.column = (counter[0]++).toFloat()
            return
        }
        b.children.forEach { assignColumns(it, counter) }
        b.column = (b.children.first().column + b.children.last().column) / 2f
    }

    private fun initInstancers() {
        listOf(sphere, cylinder).forEach { mesh ->
            mesh.setMaterial(ShaderMaterial.Companion.fromFiles("DeferredInstancedColor.vert", "DeferredInstancedColor.frag")) {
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
            instancedProperties["Color"] = { Vector4f(0.8f, 0.8f, 0.8f, 1f) }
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


    private fun obtain(pool: MutableList<InstancedNode.Instance>, instancer: InstancedNode, index: Int): InstancedNode.Instance {
        val inst = if (index < pool.size) pool[index] else instancer.addInstance().also {
            it.parent = grabber
            pool += it
        }
        inst.visible = true
        return inst
    }

    /** Places a unit cylinder (base at origin, extending along +Y) between [from] and [to]. */
    private fun placeLink(inst: InstancedNode.Instance, from: Vector3f, to: Vector3f, radius: Float) {
        val dir = Vector3f(to).sub(from)
        val len = dir.length()
        inst.spatial {
            position = Vector3f(from)
            rotation = Quaternionf().rotationTo(Vector3f(0f, 1f, 0f), dir.normalize())
            scale = Vector3f(radius, len, radius)
            needsUpdate = true
        }
        inst.instancedProperties["Color"] = { Vector4f(0.8f, 0.8f, 0.8f, 1f) }
    }


}