package com.lastwave.app.widget.sd

/**
 * The Dot Matrix widgets (Auto, Colour) and the Dot Deck widgets (the same two
 * with a control row). They add nothing of their own: refresh scheduling and the play/pause handling
 * are inherited from [SdMediaWidgetProvider], and [SdMediaWidgetController] renders each one with
 * [SdNothingWidgetViews] in the mode matching its class.
 *
 * Auto draws the cover in grayscale like the KWGT. Colour keeps the real
 * cover colours and follows the system theme, like Auto.
 */
class SdNothingSystemWidgetProvider : SdMediaWidgetProvider()

class SdNothingColorWidgetProvider : SdMediaWidgetProvider()

class SdDeckSystemWidgetProvider : SdMediaWidgetProvider()

class SdDeckColorWidgetProvider : SdMediaWidgetProvider()
