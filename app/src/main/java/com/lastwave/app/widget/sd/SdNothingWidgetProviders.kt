package com.lastwave.app.widget.sd

/**
 * The four Dot Matrix widgets. They add nothing of their own: refresh scheduling and the
 * play/pause handling are inherited from [SdMediaWidgetProvider], and [SdMediaWidgetController]
 * renders each one with [SdNothingWidgetViews] in the mode matching its class.
 *
 * Midnight, Daylight and Auto draw the cover in grayscale like the KWGT. Colour keeps the real
 * cover colours and follows the system theme, like Auto.
 */
class SdNothingDarkWidgetProvider : SdMediaWidgetProvider()

class SdNothingLightWidgetProvider : SdMediaWidgetProvider()

class SdNothingSystemWidgetProvider : SdMediaWidgetProvider()

class SdNothingColorWidgetProvider : SdMediaWidgetProvider()
