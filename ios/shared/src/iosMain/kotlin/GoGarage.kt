// The demo app's own Kotlin: in a real app this module holds the app's shared code; here, only GoGarageBD's words.
package org.ghuri.ai.demo.shared

import org.ghuri.ai.chat.LocalWord
import org.ghuri.ai.chat.PlaceWords

/** GoGarageBD's words for its place and main screen (docs/mobile-client.md, section 6). */
public val GoGarageWords: PlaceWords = PlaceWords(place = LocalWord("garage", "গ্যারেজ"), screen = LocalWord("app", "অ্যাপ"))
