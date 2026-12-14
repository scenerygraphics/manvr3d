# Changelog

## [v0.5 Snapshot-2]

### Added

- Add floating menu instead of a wrist-based menu. Spawns at the left controller, can be dragged with the drag handle ([#33](https://github.com/scenerygraphics/manvr3d/pull/33))
- Add Shift-Click behaviour in the non-VR manvr3d window to add to a selection ([#33](https://github.com/scenerygraphics/manvr3d/pull/33))
- Add Shift-Space behaviour to select a branch analogous to Mastodon ([#33](https://github.com/scenerygraphics/manvr3d/pull/33))

### Fixed

- Fix HMD position calculation in the file logging ([#33](https://github.com/scenerygraphics/manvr3d/pull/33))

## [v0.5 Snapshot]

### Added

- Add semi-automatic tracking from Mastodon; allows tracking backward, forward or both ways ([#33](https://github.com/scenerygraphics/manvr3d/pull/33))
- Improved file logging: every session gets a folder in a `manvr3d_log` folder; log records HMD, cursor and volume positions, distances and individual timings during tracking and all editing events; dumps each track to CSV ([#33](https://github.com/scenerygraphics/manvr3d/pull/33))
- Add button to attach a volume lens to a selected cell and follow it ([#33](https://github.com/scenerygraphics/manvr3d/pull/33))
- Add support for Steam Frame; utilize additional buttons for backward and forward menu cycling ([#33](https://github.com/scenerygraphics/manvr3d/pull/33), [#825](https://github.com/scenerygraphics/scenery/pull/825))
- Press and hold the right trigger to track continuously ([#33](https://github.com/scenerygraphics/manvr3d/pull/33))
- Add toggleable volume background for context when lensing is enabled; 
  enabled per default  ([#33](https://github.com/scenerygraphics/manvr3d/pull/33))
- Add VR button to mark selections as verified/completed. They appear as green ([#33](https://github.com/scenerygraphics/manvr3d/pull/33))
- Add VR buttons to hide unselected areas and reset the visibility filtering ([#33](https://github.com/scenerygraphics/manvr3d/pull/33))
- Add VR button to toggle between full track length and short track length. This shortens the track window to +/- 8 segments ([#33](https://github.com/scenerygraphics/manvr3d/pull/33))
- Add omnidirectional thumbstick movement that moves with respect to the controller direction ([#825](https://github.com/scenerygraphics/scenery/pull/825))

### Removed


### Changed

- Reposition timepoint widget to float between cursor and controller, facing upward ([#33](https://github.com/scenerygraphics/manvr3d/pull/33))
- Data axes always stick to the volume origin now ([#33](https://github.com/scenerygraphics/manvr3d/pull/33))
- Major rewrite of scenery VR backend: replaces OpenVR with OpenXR API ([#825](https://github.com/scenerygraphics/scenery/pull/825))
- Controller color is dark grey now to improve readability of menu labels ([#33](https://github.com/scenerygraphics/manvr3d/pull/33))
- Default spot color from Elephant predictions (tag set: Tracking -> unlabeled) changed from bright green to sandy ([#33](https://github.com/scenerygraphics/manvr3d/pull/33))
- Lower default lens radius (half as big) ([#33](https://github.com/scenerygraphics/manvr3d/pull/33))

### Fixed

- Debounce timepoint cycling for precise steps; keeps press-and-hold behavior for scrubbing ([#33](https://github.com/scenerygraphics/manvr3d/pull/33))
- Fix having to press the menu button twice to show the menu ([#825](https://github.com/scenerygraphics/scenery/pull/825))
- Always clear selections after spot/link edit events to prevent stale hidden selections ([#33](https://github.com/scenerygraphics/manvr3d/pull/33))
- Fix volume and mesh intersections flickering ([#829](https://github.com/scenerygraphics/scenery/pull/829))

## [0.4]

### Added

#### Desktop UI

- Add desktop UI spinner to adjust the strength of the auto-contrast calculation ([#30](https://github.com/scenerygraphics/manvr3d/pull/30))
- Add LUT preview swatches and LUT inversion toggle in the manvr3d UI ([#30](https://github.com/scenerygraphics/manvr3d/pull/30))
- Add a few new LUTS (notabily Viridis) ([#30](https://github.com/scenerygraphics/manvr3d/pull/30))
- Add spinner for link scale adjustments to the desktop UI ([#30](https://github.com/scenerygraphics/manvr3d/pull/30))

#### VR UI
- Add +/- buttons to quickly adjust volume transparency inside VR ([#30](https://github.com/scenerygraphics/manvr3d/pull/30))
- Add VR button labels for quest controllers ([#30](https://github.com/scenerygraphics/manvr3d/pull/30))
- Add VR buttons to adjust spot and track scaling analogous to manvr3d UI panel and keyboard shortcuts ([#30](https://github.com/scenerygraphics/manvr3d/pull/30))
- Add VR buttons to toggle volume auto-contrast calculation, plus individual adjustment of lower & upper bounds ([#30](https://github.com/scenerygraphics/manvr3d/pull/30))
- Add dedicated pointer for interacting with the UI when getting close to the buttons. Having to scale the annotation cursor for UI interaction is no longer required. ([#30](https://github.com/scenerygraphics/manvr3d/pull/30), [#823](https://github.com/scenerygraphics/scenery/pull/823))

#### VR tools
- Unconnected spots can be linked continuously with the controller tracking tool: When clicking into an unconnected spot, the linking process simply continues until the user clicks into a spot that already has a connection. ([#30](https://github.com/scenerygraphics/manvr3d/pull/30))
- Added volume lensing tool to aid dataset exploration and annotation in dense areas and reduce mental load for complex datasets. Works on volumes and annotations. ([#30](https://github.com/scenerygraphics/manvr3d/pull/30), [#823](https://github.com/scenerygraphics/scenery/pull/823))
- Edges can be selected and deleted with the same behaviors as spots (single click selects/deselects; dragging paints selections; clicking "delete" only deletes the connection, not the connected spots; holding "delete" will delete the connected branch including spots) ([#30](https://github.com/scenerygraphics/manvr3d/pull/30))
- Support for forward tracking: changing the playback direction now also changes the tracking direction ([#30](https://github.com/scenerygraphics/manvr3d/pull/30))

#### ELEPHANT integration
- When the graph is empty and Elephant is set to predict all timepoints, the view automatically updates to the most recently predicted timepoint ([#30](https://github.com/scenerygraphics/manvr3d/pull/30))
- Add support for uncertainty data from ELEPHANT ([#30](https://github.com/scenerygraphics/manvr3d/pull/30), [#13](https://github.com/elephant-track/elephant-client/pull/13), [#39](https://github.com/elephant-track/elephant-server/pull/39)). This requires ELEPHANT server v0.7 or higher. Pull from the latest ELEPHANT-server `main` branch to get the changes.

#### Other
- Add file-based logging of session statistics. Can be enabled via VM option `-Dmanvr3d.enableLogFile`. Enabled per default in standalone package via args file. Logs session lengths, interaction event counting and ELEPHANT prediction statistics. ([#30](https://github.com/scenerygraphics/manvr3d/pull/30))

### Removed

- Disable Ctrl-Scroll behavior from sciview in manvr3d, as this would cause the volume to shift forward/backward without the 3D instances to inherit the transformation ([#30](https://github.com/scenerygraphics/manvr3d/pull/30))
- Remove unneeded toggle at project launch that asked whether to open the manvr3d UI window; we always need that window ([#30](https://github.com/scenerygraphics/manvr3d/pull/30))


### Changed
- Faster link coloring through dual hash maps ([#30](https://github.com/scenerygraphics/manvr3d/pull/30))
- Change default LUTs: links use "plasma" now, volume uses "viridis" ([#30](https://github.com/scenerygraphics/manvr3d/pull/30))
- Rename "NN Linking" button to "Link All", since this action automatically utilizes flow-based linking when enabled in the ELEPHANT settings ([#30](https://github.com/scenerygraphics/manvr3d/pull/30))
- Slow down the observer movement behavior with the left joystick ([#30](https://github.com/scenerygraphics/manvr3d/pull/30))
- Block timepoint scrolling behavior when cell tracking is currently active ([#30](https://github.com/scenerygraphics/manvr3d/pull/30))
- Block accidental controller tracking and editing/selection behaviors during menu interaction ([#30](https://github.com/scenerygraphics/manvr3d/pull/30)) 
- Change default scenery log level to warn. Can be changed in args file ([#30](https://github.com/scenerygraphics/manvr3d/pull/30))
- Adjust auto-contrast calculation to also include the volume's min values ([#30](https://github.com/scenerygraphics/manvr3d/pull/30))
- VR buttons are now click-based to prevent accidental triggering ([#30](https://github.com/scenerygraphics/manvr3d/pull/30))

### Fixed
- Moving the dataset is now possible when the volume is invisible (it will be turned visible for the duration of the transformation) ([#30](https://github.com/scenerygraphics/manvr3d/pull/30))
- Using cosmetic spot scaling now also influences the apparent size of the cursor, making it consistent ([#30](https://github.com/scenerygraphics/manvr3d/pull/30), [#823](https://github.com/scenerygraphics/scenery/pull/823)) 
- Link colors update immediately on color mode changes ([#30](https://github.com/scenerygraphics/manvr3d/pull/30))
- Link colors now properly reflect the assigned tag sets ([#30](https://github.com/scenerygraphics/manvr3d/pull/30))
- Moving the dataset now respects the user-defined track visibility window ([#30](https://github.com/scenerygraphics/manvr3d/pull/30)
- Fix focus & timepoint syncing when using arrow keys in trackscheme together with manvr3d in a group lock ([#30](https://github.com/scenerygraphics/manvr3d/pull/30))
- Fix crash when eye tracking was selected in the UI, not ET hardware was found and the user stops the VR session ([#30](https://github.com/scenerygraphics/manvr3d/pull/30))
- Fix debug hedgehog visualization when eye tracking is active ([#30](https://github.com/scenerygraphics/manvr3d/pull/30))
- Fix occasional Vulkan crashes that happened when activating a VR session ([#823](https://github.com/scenerygraphics/scenery/pull/823))
- Volume mipmap level chosen at launch is now honored by the UI and the volume ([#30](https://github.com/scenerygraphics/manvr3d/pull/30))
- Fix out of stack space errors with Blackwell Nvidia GPUs on recent drivers by increasing stack space size in the args file ([#30](https://github.com/scenerygraphics/manvr3d/pull/30))
- Fix potential link/spot color flickering during tracking, caused by duplicate instance buffer updates ([#30](https://github.com/scenerygraphics/manvr3d/pull/30))
- Fix hidden full geometry redraws when moving the dataset with left grab, and during tracking ([#30](https://github.com/scenerygraphics/manvr3d/pull/30))
- Fix hidden double link/spot redraws when changing their respective scaling through keyboard commands (L/shift+L and O/shift+O) ([#30](https://github.com/scenerygraphics/manvr3d/pull/30))
- Fix closing behavior of the UI panel "Close" button (closes itself, sciview and linked BDV window now), and add identical behavior to the sciview window close button ([#30](https://github.com/scenerygraphics/manvr3d/pull/30))

## [0.3.1] - 2026-03-19

### Changed

- Major refactoring of codebase and connections between scenery, sciview and manvr3d ([#29](https://github.com/scenerygraphics/manvr3d/pull/29))
- Improve spot selection and draw performance by using bidirectional hashmaps and caches ([#29](https://github.com/scenerygraphics/manvr3d/pull/29))
- log level can now be changed with `-Dorg.slf4j.simpleLogger.log.graphics.scenery.manvr3d=debug` (in manvr3d.args in ./bin)

### Fixed

- Fix timepoint widget not showing text inside volumes ([#29](https://github.com/scenerygraphics/manvr3d/pull/29))
- Optimize geometry redraw calls (remove hidden double redraws) ([#29](https://github.com/scenerygraphics/manvr3d/pull/29))
- Make spot merging more robust ([#29](https://github.com/scenerygraphics/manvr3d/pull/29)
- Fix position of timepoint when predicting single timepoints ([#29](https://github.com/scenerygraphics/manvr3d/pull/29)))

## [0.3] - 2026-01-29

### Added

- Add radius tool with adjustable size to select cells, and scale the cells up or down ([#26](https://github.com/scenerygraphics/manvr3d/pull/26))
- Add recursive branch deletion by holding the delete button for 0.5s ([#25](https://github.com/scenerygraphics/manvr3d/pull/25))
- Add multiselection with radius tool, selection painting by dragging is possible ([#25](https://github.com/scenerygraphics/manvr3d/pull/25))
- Add async graph updates through worker queue ([#25](https://github.com/scenerygraphics/manvr3d/pull/25))
- Add redo button ([#26](https://github.com/scenerygraphics/manvr3d/pull/26))
- Add buttons to toggle spot/link/volume visibility ([#26](https://github.com/scenerygraphics/manvr3d/pull/26))
- Add button to merge overlapping spots with connections ([#26](https://github.com/scenerygraphics/manvr3d/pull/26), [#27](https://github.com/scenerygraphics/manvr3d/pull/27))
- Add button to merge selected spots ([#27](https://github.com/scenerygraphics/manvr3d/pull/27))
- Add button mapping manager that automatically applies different button layouts based on HMD brand ([#633](https://github.com/scenerygraphics/sciview/pull/633))
- Add experimental annotation-by-gaze-clustering algorithm for eye tracking hardware ([#633](https://github.com/scenerygraphics/sciview/pull/633))
- Add buttons to delete all spots in a timepoint or the whole graph ([#27](https://github.com/scenerygraphics/manvr3d/pull/27), [#634](https://github.com/scenerygraphics/sciview/pull/634))
- Add button to reset dataset transforms and view ([#27](https://github.com/scenerygraphics/manvr3d/pull/27), [#634](https://github.com/scenerygraphics/sciview/pull/634))
- Add resolution scaling spinner to UI ([#27](https://github.com/scenerygraphics/manvr3d/pull/27))
- Enabling VR automatically scales the sciview window to match the HMD resolution ([#622](https://github.com/scenerygraphics/sciview/pull/622))

### Removed

- Remove volume processing spinners from the UI ([#27](https://github.com/scenerygraphics/manvr3d/pull/27))

### Changed

- Unify start/stop VR button in UI ([#25](https://github.com/scenerygraphics/manvr3d/pull/25))
- Prevent VR startup without HMD connected ([#26](https://github.com/scenerygraphics/manvr3d/pull/26))
- Change default state of eye tracking UI toggle to "off" ([#27](https://github.com/scenerygraphics/manvr3d/pull/27))
- Automatically fall back to default VR when no eye tracking hardware was found ([#27](https://github.com/scenerygraphics/manvr3d/pull/27), [#634](https://github.com/scenerygraphics/sciview/pull/634))

### Fixed

- Always include whole time range when performing nearest-neighbor linking ([#25](https://github.com/scenerygraphics/manvr3d/pull/25))
- Fix timepoint wrapping between TP 0 and max TP ([#25](https://github.com/scenerygraphics/manvr3d/pull/25))
- Fix track merging behavior ([#25](https://github.com/scenerygraphics/manvr3d/pull/25))
- Fix polarity of tracks sent to Mastodon ([#25](https://github.com/scenerygraphics/manvr3d/pull/25))
- Fix spot radius representation in sciview by calculating the geometric mean for each spot ([#25](https://github.com/scenerygraphics/manvr3d/pull/25))
- Fix invisible spot selection after deletion ([#26](https://github.com/scenerygraphics/manvr3d/pull/26))
- Fix scene setup, FOV and keyboard mapping after reverting from VR to default sciview ([#633](https://github.com/scenerygraphics/sciview/pull/633), [#634](https://github.com/scenerygraphics/sciview/pull/634))
- Greatly reduce CPU load when many instances are present ([#27](https://github.com/scenerygraphics/manvr3d/pull/27))
- Fix race condition when selecting spots by mouse in sciview ([#27](https://github.com/scenerygraphics/manvr3d/pull/27))
- Fix adjacent link updates while moving a spot in VR ([#27](https://github.com/scenerygraphics/manvr3d/pull/27))

## [0.2] - 2025-04-30

_First packaged release._

### Added

- Add links from Mastodon inside sciview ([#13](https://github.com/scenerygraphics/manvr3d/pull/13))
- Use instanced geometry for faster rendering ([#13](https://github.com/scenerygraphics/manvr3d/pull/13))
- Add instance selection behavior through clicking ([#14](https://github.com/scenerygraphics/manvr3d/pull/14))
- Add spot moving and scaling ([#14](https://github.com/scenerygraphics/manvr3d/pull/14))
- Initial support for eye tracking ([#16](https://github.com/scenerygraphics/manvr3d/pull/16))
- Add mipmap selection in UI ([#16](https://github.com/scenerygraphics/manvr3d/pull/16))
- Add cell tracking with VR controller, including manual select/move/delete/add behavior ([#18](https://github.com/scenerygraphics/manvr3d/pull/18))

### Removed

- Remove three-color handling of volumes in favor of LUT colors ([#12](https://github.com/scenerygraphics/manvr3d/pull/12))

### Changed

- Change volume loading to use source and converter types ([#13](https://github.com/scenerygraphics/manvr3d/pull/13))
- Streamline keyboard handler registrations ([#13](https://github.com/scenerygraphics/manvr3d/pull/13))
- Exhhange Mastodon API with ELEPHANT API ([#15](https://github.com/scenerygraphics/manvr3d/pull/15))
- Use Miglayout instead of Gridbag layout for GUI ([#17](https://github.com/scenerygraphics/manvr3d/pull/17))

## [0.1]

_First prototype version of a sciview-Mastodon bridge._