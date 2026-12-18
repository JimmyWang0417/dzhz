import { image } from '@kit.ImageKit'
import { pdfService } from '@kit.PDFKit'

export interface PdfDimensions {
  width: number
  height: number
}

function openImportedDocument(filesDirectory: string, id: string): pdfService.PdfDocument {
  if (!/^[0-9a-f]{16}$/.test(id)) {
    throw new Error('Invalid local PDF identifier')
  }
  const document = new pdfService.PdfDocument()
  try {
    const status = document.loadDocument(filesDirectory + '/textbook-pdfs/' + id + '.pdf')
    if (status !== pdfService.ParseResult.PARSE_SUCCESS) {
      throw new Error('Unable to open imported PDF')
    }
    return document
  } catch (failure) {
    document.releaseDocument()
    throw (failure as Error)
  }
}

function checkedPage(document: pdfService.PdfDocument, index: number): pdfService.PdfPage {
  if (!Number.isSafeInteger(index) || index < 0 || index >= document.getPageCount()) {
    throw new Error('PDF page index out of bounds')
  }
  return document.getPage(index)
}

function dimensionsOf(page: pdfService.PdfPage): PdfDimensions {
  const width: number = page.getWidth()
  const height: number = page.getHeight()
  if (!Number.isFinite(width) || !Number.isFinite(height) || width <= 0 || height <= 0) {
    throw new Error('Invalid PDF page dimensions')
  }
  return { width: width, height: height }
}

export async function renderImportedPdfPage(
  filesDirectory: string,
  id: string,
  index: number,
  maxWidth: number,
  maxPixels: number,
  jpegQuality: number
): Promise<ArrayBuffer> {
  if (!Number.isSafeInteger(maxWidth) || maxWidth < 1 || maxWidth > 1440 ||
    !Number.isSafeInteger(maxPixels) || maxPixels < 1 || maxPixels > 8000000 ||
    !Number.isSafeInteger(jpegQuality) || jpegQuality < 1 || jpegQuality > 100) {
    throw new Error('Invalid PDF render limits')
  }
  const document = openImportedDocument(filesDirectory, id)
  try {
    const page = checkedPage(document, index)
    try {
      const size = dimensionsOf(page)
      const scale: number = Math.min(maxWidth / size.width, Math.sqrt(maxPixels / (size.width * size.height)))
      const width: number = Math.max(1, Math.floor(size.width * scale))
      const height: number = Math.max(1, Math.floor(size.height * scale))
      if (!Number.isSafeInteger(width) || !Number.isSafeInteger(height) || width * height > maxPixels) {
        throw new Error('Rendered PDF page exceeds the size limit')
      }
      const matrix = new pdfService.PdfMatrix()
      matrix.x = 0
      matrix.y = 0
      matrix.width = size.width
      matrix.height = size.height
      matrix.rotate = 0
      const pixels: image.PixelMap = page.getAreaPixelMap(matrix, width, height, false, true)
      try {
        const packer = image.createImagePacker()
        try {
          return await packer.packing(pixels, { format: 'image/jpeg', quality: jpegQuality })
        } finally {
          await packer.release()
        }
      } finally {
        await pixels.release()
      }
    } finally {
      page.release()
    }
  } finally {
    document.releaseDocument()
  }
}
