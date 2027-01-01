package com.xjtu.toolbox.ui.markdown

import com.xjtu.toolbox.community.communityPicture
import com.xjtu.toolbox.community.communityPictures
import com.xjtu.toolbox.community.supportsCommunityPicture

internal val githubPictures: MarkdownPictures = ByteMarkdownPictures(
    communityPictures, accepts = ::supportsCommunityPicture, load = ::communityPicture,
)
