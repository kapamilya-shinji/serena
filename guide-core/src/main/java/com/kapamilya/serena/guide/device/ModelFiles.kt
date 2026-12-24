package com.kapamilya.serena.guide.device

/**
 * Where the recognition models are, pinned to one commit of the branch models/serena-guide in this repository, and what
 * they must be. Written by tools/serena-guide/publish_models.sh.
 */
internal object ModelFiles {
    const val BASE = "https://raw.githubusercontent.com/kapamilya-shinji/serena/4f465c868bf7c6e8f0419b99ab06d60ed38afe77/"
    const val DETECTOR_BYTES = 15435437L; const val DETECTOR_SHA = "28713c0fe658226543f8f70d62fe847cf1a01ab7b4b9067160fc7be42291f7f3"
    const val SCENE_BYTES = 30572772L; const val SCENE_SHA = "630fb1ffdd08348f38e4aea938a00c86f49426205059458631443d7e30c44abf"
    const val TEXT_FIND_BYTES = 9880512L; const val TEXT_FIND_SHA = "d73e0058b7a8086bbd57f3d10b8bcd4ff95363f67e06e2762b5e814fe9c9410e"
    const val TEXT_READ_BYTES = 21159378L; const val TEXT_READ_SHA = "5435fd747c9e0efe15a96d0b378d5bd157e9492ed8fd80edf08f30d02fa24634"
    const val LETTERS_BYTES = 74947L; const val LETTERS_SHA = "b5f2bfe2bdd9448429e3e82b51c789775d9b42f2403d082b00662eb77e401c5d"
    const val PALM_BYTES = 3905734L; const val PALM_SHA = "78ff51c38496b7fc8b8ebdb6cc8c1abb02fa6c38427c6848254cdaba57fcce7c"
    const val HAND_BYTES = 4099621L; const val HAND_SHA = "db0898ae717b76b075d9bf563af315b29562e11f8df5027a1ef07b02bef6d81c"
}
