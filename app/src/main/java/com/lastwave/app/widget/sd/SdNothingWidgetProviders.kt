package com.lastwave.app.widget.sd

/**
 * The Dot Matrix widgets (Midnight, Daylight, Auto, Colour) and the Dot Deck widgets (the same four
 * with a control row). They add nothing of their own: refresh scheduling and the play/pause handling
 * are inherited from [SdMediaWidgetProvider], and [SdMediaWidgetController] renders each one with
 * [SdNothingWidgetViews] in the mode matching its class.
 *
 * Midnight, Daylight and Auto draw the cover in grayscale like the KWGT. Colour keeps the real
 * cover colours and follows the system theme, like Auto.
 */
class SdNothingDarkWidgetProvider : SdMediaWidgetProvider()

class SdNothingLightWidgetProvider : SdMediaWidgetProvider()

class SdNothingSystemWidgetProvider : SdMediaWidgetProvider()

class SdNothingColorWidgetProvider : SdMediaWidgetProvider()

class SdDeckDarkWidgetProvider : SdMediaWidgetProvider()

class SdDeckLightWidgetProvider : SdMediaWidgetProvider()

class SdDeckSystemWidgetProvider : SdMediaWidgetProvider()

class SdDeckColorWidgetProvider : SdMediaWidgetProvider()
