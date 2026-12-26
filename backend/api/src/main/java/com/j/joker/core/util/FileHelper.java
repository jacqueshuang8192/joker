package com.j.joker.core.util;

import org.apache.commons.lang3.StringUtils;

import com.j.joker.core.constants.YTConstants;

public class FileHelper {

	/**
	 * 根据base64字符/上传类型上传文件
	 * @param base64Str
	 * @param type
	 * @return
	 */
	public static String uploadFile(String base64Str,String type){
		String filePrefix=YTConstants.TYPE_DEFAULT;
		if(StringUtils.isNotBlank(type)){
			if (!type.matches("^[A-Za-z0-9_-]{1,32}$")) {
				throw new IllegalArgumentException("非法上传目录类型");
			}
			filePrefix=type;
		}
		String uploadSrc=ConfigUtil.get("upload.src");
		String suffix=ConfigUtil.get("upload.image.suffix", ".png");
		String name=RadomUtil.getCharAndNumr(10, YTConstants.RADOM_OUT_ALL);
		
		//文件名称
		String fileName=name+suffix;
		java.nio.file.Path baseDir = java.nio.file.Path.of(uploadSrc == null ? "" : uploadSrc).toAbsolutePath().normalize();
		java.nio.file.Path targetDir = baseDir.resolve(filePrefix).normalize();
		if (!targetDir.startsWith(baseDir)) {
			throw new IllegalArgumentException("上传路径越界");
		}
		//文件路径
		String filePath=targetDir.toString();
		//数据库路径
		String url=filePrefix+"/"+fileName;
		Boolean result= Base64Util.generateImage(base64Str, filePath,fileName);
		if(result){
			return url;
		}else{
			return "";
		}
	}
}
