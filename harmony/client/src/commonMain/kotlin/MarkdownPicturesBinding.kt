package com.xjtu.toolbox.ui.markdown

import com.xjtu.toolbox.community.communityPicture
import com.xjtu.toolbox.community.communityPictures

internal val githubPictures: MarkdownPictures = ByteMarkdownPictures(communityPictures, ::communityPicture)
