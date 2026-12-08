package com.briankamangagroup.briankamangagroup_information_management_system.dto;

import java.util.List;

public record UpdateWorkbookRequest(List<ImportedFileTableDto> tables) {
}
