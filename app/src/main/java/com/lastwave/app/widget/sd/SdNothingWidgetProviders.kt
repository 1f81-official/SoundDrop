package com.lastwave.app.widget.sd

/**
 * The three Nothing Media widgets. They add nothing of their own: refresh scheduling and the
 * play/pause handling are inherited from [SdMediaWidgetProvider], and [SdMediaWidgetController]
 * renders each one with [SdNothingWidgetViews] in the mode matching its class.
 */
class SdNothingDarkWidgetProvider : SdMediaWidgetProvider()

class SdNothingLightWidgetProvider : SdMediaWidgetProvider()

class SdNothingSystemWidgetProvider : SdMediaWidgetProvider()
