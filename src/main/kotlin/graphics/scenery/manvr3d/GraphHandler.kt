package graphics.scenery.manvr3d

import graphics.scenery.manvr3d.util.GeometryHandler.LinkNode
import graphics.scenery.utils.extensions.max
import graphics.scenery.utils.extensions.toDoubleArray
import graphics.scenery.utils.lazyLogger
import org.joml.Vector3f
import org.mastodon.collection.RefCollections
import org.mastodon.collection.RefList
import org.mastodon.collection.RefSet
import org.mastodon.mamut.ProjectModel
import org.mastodon.mamut.model.Link
import org.mastodon.mamut.model.Spot
import org.mastodon.model.tag.TagSetStructure
class GraphHandler(
    val mastodon: ProjectModel,
    val manvr3d: Manvr3dMain,
    var onSelectionChanged: (() -> Unit)? = null
) {
    val logger by lazyLogger()

    private val graph = mastodon.model.graph
    private val selection = mastodon.selectionModel

    /** Runs [block] under the graph write lock with BDV updates paused, sets an undo point and notifies listeners. */
    private inline fun editGraph(block: () -> Unit) {
        manvr3d.bdvNotifier?.lockUpdates = true
        graph.lock.writeLock().lock()
        try {
            block()
            mastodon.model.setUndoPoint()
        } finally {
            graph.lock.writeLock().unlock()
            manvr3d.bdvNotifier?.lockUpdates = false
            graph.notifyGraphChanged()
        }
    }

    fun selectSpot(spot: Spot) = selection.setSelected(spot, true)

    private fun deselectSpot(spot: Spot) = selection.setSelected(spot, false)

    fun selectLink(linkNode: LinkNode) = selection.setSelected(linkNode.link, true)

    fun deselectLink(linkNode: LinkNode) = selection.setSelected(linkNode.link, false)


    fun selectBranchFromSelection() {
        // Grab all selected spots, or source spots from selected edges
        val seeds = RefCollections.createRefSet(graph.vertices())
        seeds.addAll(selection.selectedVertices)
        selection.selectedEdges.forEach { seeds.add(it.source) }
        if (seeds.isEmpty()) { return }

        val branch = RefCollections.createRefSet(graph.vertices())

        // Traverse all selected spots, gather the branch of them only if they weren't traversed yet
        seeds.forEach { spot ->
            if (!branch.contains(spot)) {
                branch.addAll(gatherLineage(spot))
            }
        }

        // Now also prepare the edge selection
        val edges = RefCollections.createRefSet(graph.edges())
        branch.forEach { edges.addAll(it.outgoingEdges()) }

        // Set all newly found spots and edges to selected
        selection.pauseListeners()
        selection.setVerticesSelected(branch, true)
        selection.setEdgesSelected(edges, true)
        selection.resumeListeners()
        onSelectionChanged?.invoke()
    }

    /** Fills [spots] with the selected spots of timepoint [tp] and [adjacentEdges] with their adjacent edge indices. */
    fun collectSelectedSpots(tp: Int, spots: RefList<Spot>, adjacentEdges: MutableList<Int>? = null) {
        spots.clear()
        selection.selectedVertices.forEach {
            if (it.timepoint == tp) spots.add(it)
        }
        adjacentEdges?.let { edges ->
            edges.clear()
            spots.forEach { s ->
                s.edges().forEach {
                    edges.add(it.internalPoolIndex)
                }
            }
        }
    }

    val VERIFIED_SET = "Status"
    val VERIFIED_TAG = "Completed"

    private fun findTag(tagSetName: String, tagName: String): Pair<TagSetStructure.TagSet, TagSetStructure.Tag>? {
        val ts = mastodon.model.tagSetModel.tagSetStructure.tagSets.find { it.name == tagSetName } ?: return null
        val tag = ts.tags.find { it.label() == tagName } ?: return null
        return ts to tag
    }

    /** Returns a cheap per-spot check. Resolve it once per color pass, not once per spot. */
    fun verifiedSpotCheck(): (Spot) -> Boolean {
        val (ts, tag) = findTag(VERIFIED_SET, VERIFIED_TAG) ?: return { false }
        val map = mastodon.model.tagSetModel.vertexTags.tags(ts)
        return { map.get(it) == tag }
    }
    fun verifiedLinkCheck(): (Link) -> Boolean {
        val (ts, tag) = findTag(VERIFIED_SET, VERIFIED_TAG) ?: return { false }
        val map = mastodon.model.tagSetModel.edgeTags.tags(ts)
        return { map.get(it) == tag }
    }

    /** Grabs the selection and applies the [VERIFIED_TAG] to it. */
    fun markSelectionVerified() {
        manvr3d.enqueueUpdate("markSelectionVerified") {
            val (_, tag) = findTag(VERIFIED_SET, VERIFIED_TAG) ?: run {
                logger.warn("Tag set '$VERIFIED_SET' with tag '$VERIFIED_TAG' not found.")
                return@enqueueUpdate
            }
            if (selection.isEmpty) return@enqueueUpdate
            val tags = mastodon.model.tagSetModel
            selection.selectedEdges.forEach { tags.edgeTags.set(it, tag) }
            selection.selectedVertices.forEach { s ->
                tags.vertexTags.set(s, tag)
                s.outgoingEdges().forEach { e -> if (selection.isSelected(e.target)) tags.edgeTags.set(e, tag) }
            }
            mastodon.model.setUndoPoint()
            onSelectionChanged?.invoke()
        }
    }

    /** Takes a tag set name and a tag name and tries to apply it to the selected [spots]. Uses all spots if [spots] is null.
     * Returns false if either name can't be found. */
    fun applyTagToSpots(tagSetName: String, tagName: String, spots: List<Spot>? = null): Boolean {
        val (ts, tag) = findTag(tagSetName, tagName) ?: return false
        val tsModel = mastodon.model.tagSetModel
        val spots = spots ?: mastodon.model.graph.vertices()
        spots.forEach { s ->
            tsModel.vertexTags.set(s, tag)
            s.outgoingEdges().forEach {e ->
                tsModel.edgeTags.set(e, tag)
            }
        }
        return true
    }

    /** Deletes selected spots/edges, or adds a new spot if nothing is selected (same VR button for both).
     * @param tp the current timepoint
     * @param radius of the spot
     * @param sciviewPos position indicating where to add the spot. Uses sciview space if [isWorldSpace] is true, otherwise
     * assumes Mastodon coordinates.
     * @param deleteBranch deletes the whole lineage of each selected spot/edge instead of just the element. */
    fun addOrRemoveSpotsAndEdges(tp: Int, sciviewPos: Vector3f, radius: Float, deleteBranch: Boolean, isWorldSpace: Boolean) {
        manvr3d.enqueueUpdate("addOrRemoveSpotsAndEdges(tp=$tp)") {
            val selection = mastodon.selectionModel
            val hadSelection = !selection.selectedVertices.isEmpty() || !selection.selectedEdges.isEmpty()
            if (!selection.selectedVertices.isEmpty()) {
                deleteSelectedSpots(deleteBranch)
            }
            // Deleting spots also removes their edges, so check again
            if (!selection.selectedEdges.isEmpty()) {
                deleteSelectedEdges(deleteBranch)
            }
            if (!hadSelection) {
                addSpot(tp, sciviewPos, radius, isWorldSpace)
            }
        }
    }

    /** Delete either the selected spots or delete all connected spots as well if [deleteBranch] is true. */
    private fun deleteSelectedSpots(deleteBranch: Boolean) {
        val graph = mastodon.model.graph
        if (deleteBranch) {
            logger.info("Deleting the whole branch...")
            editGraph {
                // Fully collected before the first removal, so the live selection set can change safely afterwards
                collectLineages(mastodon.selectionModel.selectedVertices).forEach { graph.remove(it) }
            }
            manvr3d.fileLogger.incrementBranchDeleted()
            manvr3d.recordVREditEvent("Branch deleted")
        } else {
            deleteSpots(mastodon.selectionModel.selectedVertices)
            manvr3d.recordVREditEvent("Spots deleted")
        }
        clearSpotSelection()
    }

    /** Delete either the selected edges or delete all connected spots as well if [deleteBranch] is true. */
    private fun deleteSelectedEdges(deleteBranch: Boolean) {
        val graph = mastodon.model.graph
        editGraph {
            // Copy first: removing edges also removes them from the live selection set
            val edges = RefCollections.createRefSet(graph.edges())
            edges.addAll(mastodon.selectionModel.selectedEdges)
            if (deleteBranch) {
                val sourceRef = graph.vertexRef()
                val sources = RefCollections.createRefSet(graph.vertices())
                edges.forEach { sources.add(it.getSource(sourceRef)) }
                graph.releaseRef(sourceRef)
                collectLineages(sources).forEach { graph.remove(it) }
            } else {
                edges.forEach { graph.remove(it) }
            }
        }
        if (deleteBranch) {
            manvr3d.fileLogger.incrementBranchDeleted()
            manvr3d.recordVREditEvent("Branch deleted")
        } else {
            manvr3d.fileLogger.incrementEdgeDeleted()
            manvr3d.recordVREditEvent("Edges deleted")
        }
        clearLinkSelection()
    }

    /** Add a spot to Mastodon.
     * @param tp the current timepoint
     * @param radius of the spot
     * @param sciviewPos position indicating where to add the spot. Uses sciview space if [isWorldSpace] is true, otherwise
     * assumes Mastodon coordinates. */
    private fun addSpot(tp: Int, sciviewPos: Vector3f, radius: Float, isWorldSpace: Boolean) {
        val graph = mastodon.model.graph
        val pos = if (isWorldSpace) manvr3d.sciviewToMastodonCoords(sciviewPos) else sciviewPos
        val bb = manvr3d.volumeNode.boundingBox
        if (bb == null) {
            logger.warn("Not adding new spot, volume has no bounding box!")
            return
        }
        if (!bb.isInside(pos)) {
            logger.warn("Not adding new spot, $pos is outside the volume!")
            manvr3d.flashVolumeGrid()
            return
        }
        val localRadius = manvr3d.sciviewToMastodonScale().max() * radius
        editGraph {
            val spotRef = graph.vertexRef()
            val spot = graph.addVertex(spotRef).init(tp, pos.toDoubleArray(), localRadius.toDouble())
            // Mark manually added spots as fully confident if a quality feature exists
            manvr3d.qualityFeature?.set(spot, 1.0)
            graph.releaseRef(spotRef)
        }
        logger.info("Added new spot at position $pos, radius is $localRadius")
        manvr3d.fileLogger.incrementSpotAdded()
        manvr3d.recordVREditEvent("Spot added")
    }

    /** Delete this spot and everything before or after it, depending on [downward]. Ancestors are only deleted
     * until the next encountered division. Descendants are deleted including child branches. */
    fun deleteDirectionalAndUpdate(downward: Boolean) {
        val graph = manvr3d.mastodon.model.graph
        val selected = mastodon.selectionModel.selectedVertices
        val spotList = RefCollections.createRefSet(graph.vertices())
        val spotRef = graph.vertexRef()
        selected.forEach { spot ->
            spotRef.refTo(spot)
            val list = if (!downward) {
                gatherAncestorsUntilDivision(spot)
            } else {
                gatherDescendants(spot)
            }
            list.forEach { s ->
                if (s !in spotList) {
                    spotList.add(s)
                }
            }
        }
        graph.releaseRef(spotRef)
        deleteSpots(spotList)
    }

    /** Deletes the passed spots from the graph. */
    fun deleteSpots(spots: RefSet<Spot>) {
        manvr3d.enqueueUpdate("deleteSpots(count=${spots.size})") {
            editGraph {
                spots.forEach {
                    mastodon.model.graph.remove(it)
                    logger.debug("Deleted spot {}", it)
                }
                manvr3d.fileLogger.incrementSpotDeleted()
            }
            clearSpotSelection()
        }
    }

    fun clearSpotSelection(updateColors: Boolean = true) {
        mastodon.focusModel.focusVertex(null)
        mastodon.selectionModel.clearSelection()
        mastodon.highlightModel.clearHighlight()
        // If a selection was present, this label text was "Del" -> change it back to default
        if (manvr3d.isVRactive) {
            manvr3d.vrTracking.buttonMapper.let {
                it.mapper.updateLabel(it.ADD_DELETE_RESET, "Add", it.defaultColor)
            }
        }
        if (updateColors) {
            onSelectionChanged?.invoke()
        }
    }

    fun clearLinkSelection() {
        mastodon.selectionModel.clearSelection()
        mastodon.highlightModel.clearHighlight()
        if (manvr3d.isVRactive) {
            manvr3d.vrTracking.buttonMapper.let {
                it.mapper.updateLabel(it.ADD_DELETE_RESET, "Add", it.defaultColor)
            }
        }
        onSelectionChanged?.invoke()
    }

    /** Root of the track containing [start]. Follows the first parent on merges. */
    private fun findRoot(start: Spot, ref: Spot): Spot {
        val graph = mastodon.model.graph
        val parentRef = graph.vertexRef()
        ref.refTo(start)
        while (ref.incomingEdges().size() > 0) {
            ref.incomingEdges().first().getSource(parentRef)
            ref.refTo(parentRef)
        }
        graph.releaseRef(parentRef)
        return ref
    }

    /** [start] and everything below it, including all sub-branches. */
    fun gatherDescendants(start: Spot): RefSet<Spot> {
        val graph = mastodon.model.graph
        val result = RefCollections.createRefSet(graph.vertices())
        val stack = RefCollections.createRefStack(graph.vertices())
        val currentRef = graph.vertexRef()
        val targetRef = graph.vertexRef()
        stack.push(start)
        while (!stack.isEmpty()) {
            val current = stack.pop(currentRef)
            // Merges: skip spots already reached through another parent
            if (!result.add(current)) continue
            current.outgoingEdges().forEach { edge -> stack.push(edge.getTarget(targetRef)) }
        }
        graph.releaseRef(currentRef)
        graph.releaseRef(targetRef)
        return result
    }

    /** The whole lineage tree [spot] belongs to. */
    fun gatherLineage(spot: Spot): RefSet<Spot> {
        val rootRef = mastodon.model.graph.vertexRef()
        val result = gatherDescendants(findRoot(spot, rootRef))
        mastodon.model.graph.releaseRef(rootRef)
        return result
    }

    /** Union of the lineages of all [starts]. Skips starts already covered by an earlier lineage. */
    private fun collectLineages(starts: Collection<Spot>): RefSet<Spot> {
        val result = RefCollections.createRefSet(mastodon.model.graph.vertices())
        for (start in starts) {
            if (start in result) continue
            result.addAll(gatherLineage(start))
        }
        return result
    }

    /** [start] and its ancestors, stopping before the first division or merge, so that sister lineages stay intact. */
    fun gatherAncestorsUntilDivision(start: Spot): RefList<Spot> {
        val graph = mastodon.model.graph
        val result = RefCollections.createRefList(graph.vertices())
        val currentRef = graph.vertexRef()
        val parentRef = graph.vertexRef()
        currentRef.refTo(start)
        result.add(currentRef)
        while (currentRef.incomingEdges().size() == 1) {
            currentRef.incomingEdges().first().getSource(parentRef)
            if (parentRef.outgoingEdges().size() > 1) break
            result.add(parentRef)
            currentRef.refTo(parentRef)
        }
        graph.releaseRef(currentRef)
        graph.releaseRef(parentRef)
        return result
    }

    /** One path through [start]: all ancestors up to the root, then descendants following the first child.
     * Never contains two spots in the same timepoint, so it's safe to use for following a single cell. */
    fun gatherSinglePath(start: Spot): RefList<Spot> {
        val graph = mastodon.model.graph
        val result = RefCollections.createRefList(graph.vertices())
        val currentRef = graph.vertexRef()
        val nextRef = graph.vertexRef()
        currentRef.refTo(start)
        result.add(currentRef)
        // move upwards and gather all ancestors
        while (currentRef.incomingEdges().size() > 0) {
            currentRef.incomingEdges().first().getSource(nextRef)
            result.add(nextRef)
            currentRef.refTo(nextRef)
        }
        // move downwards and gather all children
        currentRef.refTo(start)
        while (currentRef.outgoingEdges().size() > 0) {
            currentRef.outgoingEdges().first().getTarget(nextRef)
            result.add(nextRef)
            currentRef.refTo(nextRef)
        }
        graph.releaseRef(currentRef)
        graph.releaseRef(nextRef)
        return result
    }
}