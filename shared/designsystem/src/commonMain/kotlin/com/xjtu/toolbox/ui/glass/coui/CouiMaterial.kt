package com.xjtu.toolbox.ui.glass.coui

/** 两层材质混色的着色器函数：先混亮度、再叠加，只作用于背景输入。 */
internal const val CouiMaterialShaderFunctions = """
    float lum(float3 color) {
        return dot(color, float3(0.3, 0.59, 0.11));
    }

    float3 luminosity(float3 source, float3 destination) {
        float destinationLum = lum(destination);
        float sourceLum = lum(source);
        float3 color = destination + (sourceLum - destinationLum);
        float minColor = min(min(color.x, color.y), color.z);
        float maxColor = max(max(color.x, color.y), color.z);
        if (minColor < 0.0) {
            return sourceLum + ((color - sourceLum) * sourceLum) / (sourceLum - minColor);
        } else if (maxColor > 1.0) {
            return sourceLum + ((color - sourceLum) * (1.0 - sourceLum)) / (maxColor - sourceLum);
        }
        return color;
    }

    float overlay(float source, float destination) {
        return destination < 0.5
            ? 2.0 * source * destination
            : 1.0 - 2.0 * (1.0 - source) * (1.0 - destination);
    }

    float3 overlay(float3 source, float3 destination) {
        return float3(
            overlay(source.x, destination.x),
            overlay(source.y, destination.y),
            overlay(source.z, destination.z)
        );
    }

    half4 couiMaterial(half4 inColor, float4 mixColor, float4 blendColor) {
        float3 luminosityColor = luminosity(mixColor.rgb, inColor.rgb);
        inColor.rgb = mix(inColor.rgb, luminosityColor, mixColor.a);
        float3 overlayColor = overlay(blendColor.rgb, inColor.rgb);
        inColor.rgb = mix(inColor.rgb, overlayColor, blendColor.a);
        return inColor;
    }
"""
